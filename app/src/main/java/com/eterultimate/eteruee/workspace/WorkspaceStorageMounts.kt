package com.eterultimate.eteruee.workspace

import android.content.Context
import com.eterultimate.eteruee.data.model.normalizeStorageMountPath
import java.io.File

/** Additional mounts belong to EterUee's single default workspace. They do not grant permissions. */
object WorkspaceStorageMounts {
    private fun preferences(context: Context) =
        context.getSharedPreferences("workspace_mounts", Context.MODE_PRIVATE)

    fun selected(context: Context): List<String> =
        preferences(context).getStringSet(DEFAULT_WORKSPACE_ROOT, emptySet()).orEmpty().sorted()

    private fun checkedPath(input: String): String {
        val path = normalizeStorageMountPath(input)
        val directory = File(path).canonicalFile
        // Check again after following symbolic links. PRoot treats ':' as a bind destination delimiter.
        require(normalizeStorageMountPath(directory.path) == directory.path)
        require(directory.isDirectory && directory.canRead() && directory.canExecute())
        return directory.path
    }

    fun activePaths(context: Context): List<String> =
        selected(context).filter { runCatching { checkedPath(it) == it }.getOrDefault(false) }

    @Synchronized
    fun add(context: Context, input: String) {
        val paths = selected(context).toSet() + checkedPath(input)
        preferences(context).edit().putStringSet(DEFAULT_WORKSPACE_ROOT, paths).apply()
    }

    @Synchronized
    fun remove(context: Context, path: String) {
        preferences(context).edit().putStringSet(DEFAULT_WORKSPACE_ROOT, selected(context).toSet() - path).apply()
    }
}
