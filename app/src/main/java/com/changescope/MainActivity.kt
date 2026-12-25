package com.changescope

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.changescope.domain.Method
import com.changescope.ui.AppViewModel
import com.changescope.ui.Screen
import com.changescope.ui.account.SettingsScreen
import com.changescope.ui.analysis.AnalysisScreen
import com.changescope.ui.compare.CompareScreen
import com.changescope.ui.history.HistoryScreen
import com.changescope.ui.home.HomeScreen
import com.changescope.ui.insights.InsightsScreen
import com.changescope.ui.legal.AboutScreen
import com.changescope.ui.legal.PrivacyScreen
import com.changescope.ui.legal.TermsScreen
import com.changescope.ui.projects.ProjectsScreen
import com.changescope.ui.pulls.PullsScreen
import com.changescope.ui.research.StudyScreen
import com.changescope.ui.theme.ChangeScopeTheme
import com.changescope.ui.timelapse.TimelapseScreen
import com.changescope.watch.Watcher

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) vm.message = "Notifications are off for DELTA, so watched repositories cannot alert you. Turn them on in Android settings."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ChangeScopeTheme { App(vm, ::requestNotifications) } }
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** A watch notification opens the comparison of the two commits it reported. */
    private fun handle(intent: Intent?) {
        val projectId = intent?.getLongExtra(EXTRA_COMPARE_PROJECT, -1L) ?: -1L
        val base = intent?.getStringExtra(EXTRA_BASE) ?: return
        val target = intent.getStringExtra(EXTRA_TARGET) ?: return
        if (projectId < 0) return
        intent.removeExtra(EXTRA_COMPARE_PROJECT)
        vm.startAnalysis(projectId, base, target, Method.COMBINED, external = true)
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !Watcher.canNotify(this)) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    companion object {
        const val EXTRA_COMPARE_PROJECT = "compare_project"
        const val EXTRA_BASE = "base"
        const val EXTRA_TARGET = "target"
    }
}

@Composable
fun App(vm: AppViewModel, requestNotifications: () -> Unit = {}) {
    BackHandler(enabled = vm.stack.size > 1) { vm.back() }
    when (val s = vm.screen) {
        Screen.Home -> HomeScreen(vm)
        Screen.Projects -> ProjectsScreen(vm)
        is Screen.Compare -> CompareScreen(vm, s.projectId, s.base, s.target)
        is Screen.Analysis -> AnalysisScreen(vm, s.id)
        Screen.History -> HistoryScreen(vm)
        is Screen.Study -> StudyScreen(vm, s.projectId)
        is Screen.Insights -> InsightsScreen(vm, s.projectId)
        is Screen.Pulls -> PullsScreen(vm, s.projectId)
        is Screen.Timelapse -> TimelapseScreen(vm, s.projectId)
        is Screen.CherryPick -> com.changescope.ui.cherrypick.CherryPickScreen(vm, s.projectId)
        Screen.Settings -> SettingsScreen(vm, requestNotifications)
        Screen.About -> AboutScreen(vm)
        Screen.Terms -> TermsScreen(vm)
        Screen.Privacy -> PrivacyScreen(vm)
    }
}
