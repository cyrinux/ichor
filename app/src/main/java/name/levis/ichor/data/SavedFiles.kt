package name.levis.ichor.data

import java.io.File

/**
 * Whether [dir] holds at least one finished file that [isSaved] recognises by name (a capture or
 * a support bundle; partial files are not). Reads the folder: call it off the main thread.
 * Settings → Privacy shows a door to a list only when this is true.
 */
fun hasSavedFiles(dir: File, isSaved: (String) -> Boolean): Boolean =
    dir.listFiles { f -> f.isFile && isSaved(f.name) }?.isNotEmpty() == true
