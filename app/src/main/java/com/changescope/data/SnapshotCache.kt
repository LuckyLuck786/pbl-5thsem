package com.changescope.data

import com.changescope.domain.RepoRef
import com.changescope.domain.Snapshot
import java.io.File

/**
 * Keeps downloaded zipballs in app-private storage so graphs and analyses can be rebuilt offline.
 * Each repository keeps its [KEEP_PER_REPO] most recently used snapshots.
 */
class SnapshotCache(private val root: File, private val github: GitHubClient) {

    fun dir(ref: RepoRef) = File(root, "snapshots/${ref.owner}__${ref.name}").apply { mkdirs() }

    fun file(ref: RepoRef, sha: String) = File(dir(ref), "$sha.zip")

    fun has(ref: RepoRef, sha: String) = file(ref, sha).isFile

    /** Returns the snapshot, downloading it first when it is not cached. */
    fun load(ref: RepoRef, sha: String, allText: Boolean = false, onDownload: (Long) -> Unit = {}): Snapshot {
        val f = file(ref, sha)
        if (!f.isFile) {
            github.downloadZip(ref, sha, f, SnapshotReader.MAX_TOTAL_BYTES, onDownload)
            prune(ref)
        }
        f.setLastModified(System.currentTimeMillis())
        return f.inputStream().use { SnapshotReader.read(sha, it, allText) }
    }

    fun deleteAll(ref: RepoRef) { dir(ref).deleteRecursively() }

    private fun prune(ref: RepoRef) {
        dir(ref).listFiles { f -> f.name.endsWith(".zip") }?.sortedByDescending { it.lastModified() }?.drop(KEEP_PER_REPO)?.forEach { it.delete() }
    }

    companion object { const val KEEP_PER_REPO = 60 }
}
