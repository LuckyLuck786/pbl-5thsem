package com.changescope.watch

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.changescope.MainActivity
import com.changescope.R
import com.changescope.analysis.Impact
import com.changescope.data.Services
import com.changescope.domain.DeltaError
import com.changescope.domain.Method
import com.changescope.domain.Project
import kotlin.concurrent.thread

/** What one check found for one repository. */
data class WatchHit(val project: Project, val from: String, val to: String, val changed: List<String>, val affected: List<String>)

/**
 * Checks watched repositories for new commits and tells the user when a new commit changes or affects a starred function.
 * Runs from a periodic JobScheduler job (no extra library) and from "Check now" in the app.
 */
object Watcher {
    private const val JOB_ID = 4711
    private const val PERIOD_MS = 30 * 60 * 1000L
    private const val CHANNEL = "watch"

    fun schedule(context: Context, on: Boolean) {
        val js = context.getSystemService(JobScheduler::class.java)
        if (!on) { js.cancel(JOB_ID); return }
        if (js.getPendingJob(JOB_ID) != null) return
        js.schedule(
            JobInfo.Builder(JOB_ID, ComponentName(context, WatchJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(PERIOD_MS)
                .setPersisted(true)
                .build()
        )
    }

    /** Checks every watched repository once. Returns hits (also posted as notifications when [notify]). */
    fun check(context: Context, notify: Boolean): List<WatchHit> {
        val s = Services.get(context)
        val hits = mutableListOf<WatchHit>()
        for (p in s.store.projects().filter { it.watch }) {
            val stars = s.store.stars(p.id)
            val latest = s.github.commits(s.ref(p), p.branch, 1).firstOrNull()?.sha ?: continue
            val from = p.watchSha ?: p.headSha ?: latest
            if (latest == from) continue
            if (stars.isNotEmpty()) {
                val r = Impact.analyze(s.graph(p, from), s.graph(p, latest), Method.COMBINED)
                val changed = stars.filter { it in r.changedIds || r.deleted.any { d -> d.id == it } }
                val affected = stars.filter { it !in changed && (r.dist[it] ?: 0) > 0 }
                if (changed.isNotEmpty() || affected.isNotEmpty()) hits += WatchHit(p, from, latest, changed, affected)
            }
            s.store.setWatch(p.id, true, latest)
        }
        if (notify) hits.forEach { post(context, it) }
        return hits
    }

    fun canNotify(context: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun post(context: Context, h: WatchHit) {
        if (!canNotify(context)) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Watched repositories", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "A new commit changed or affected a function you starred."
        })
        val names = (h.changed + h.affected).map { it.substringAfter("::") }
        val text = buildList {
            if (h.changed.isNotEmpty()) add("Changed: ${h.changed.joinToString { it.substringAfter("::") }}")
            if (h.affected.isNotEmpty()) add("Affected: ${h.affected.joinToString { it.substringAfter("::") }}")
        }.joinToString(". ")
        val open = PendingIntent.getActivity(context, h.project.id.toInt(), Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_COMPARE_PROJECT, h.project.id).putExtra(MainActivity.EXTRA_BASE, h.from).putExtra(MainActivity.EXTRA_TARGET, h.to)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = android.app.Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_delta)
            .setContentTitle("${h.project.fullName}: ${names.size} starred function${if (names.size == 1) "" else "s"} hit by ${h.to.take(7)}")
            .setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(h.project.id.toInt(), n)
    }
}

class WatchJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread(name = "delta-watch") {
            var retry = false
            try {
                Watcher.check(applicationContext, notify = true)
            } catch (e: DeltaError) {
                // Offline or rate-limited: try again on the next period rather than failing loudly in the background.
                android.util.Log.w("DELTA", "watch check skipped: ${e.message}")
                retry = e.code == "OFFLINE" || e.code == "TIMEOUT"
            } catch (e: Exception) {
                android.util.Log.e("DELTA", "watch check failed", e)
            } finally {
                jobFinished(params, retry)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}
