package org.un1box.android

import android.content.Context
import java.io.File
import java.io.FileInputStream

/**
 * Resolves a packaged Android PIE helper in the package manager's extracted native-library
 * directory. The manifest enables extractNativeLibs so these ELF executables live on an
 * executable filesystem; copying them into app data/code_cache can be denied by SELinux.
 */
internal object AppNativeExecutable {
    fun stage(context: Context, packagedName: String, executableName: String): File {
        require(packagedName.matches(Regex("[A-Za-z0-9_.-]+"))) { "Invalid packaged executable name" }
        require(executableName.matches(Regex("[A-Za-z0-9_.-]+"))) { "Invalid staged executable name" }
        val executable = File(context.applicationInfo.nativeLibraryDir, packagedName)
        check(executable.isFile && executable.length() >= 4L) {
            "Required native executable is missing from this build: $packagedName"
        }
        val header = ByteArray(4)
        FileInputStream(executable).use { input ->
            check(input.read(header) == 4 && header.contentEquals(byteArrayOf(0x7f, 0x45, 0x4c, 0x46))) {
                "Packaged helper is not a valid ELF executable: $packagedName"
            }
        }
        check(executable.canExecute()) {
            "Packaged native executable lacks execute permission in nativeLibraryDir: ${executable.absolutePath}"
        }
        return executable
    }
}
