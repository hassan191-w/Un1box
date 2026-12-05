package org.un1box.android

import android.content.Context
import android.system.Os
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/** Copies packaged Android PIE helpers out of the read-only native-library directory before exec. */
internal object AppNativeExecutable {
    fun stage(context: Context, packagedName: String, executableName: String): File {
        require(packagedName.matches(Regex("[A-Za-z0-9_.-]+"))) { "Invalid packaged executable name" }
        require(executableName.matches(Regex("[A-Za-z0-9_.-]+"))) { "Invalid staged executable name" }
        val packaged = File(context.applicationInfo.nativeLibraryDir, packagedName)
        check(packaged.isFile && packaged.length() >= 4L) {
            "Required native executable is missing from this build: $packagedName"
        }

        val directory = File(context.codeCacheDir, "native-bin")
        check(directory.isDirectory || directory.mkdirs()) {
            "Cannot create the app's private executable directory: ${directory.absolutePath}"
        }
        val destination = File(directory, executableName)
        if (!destination.isFile || destination.length() != packaged.length()) {
            val temporary = File.createTempFile("stage-", ".tmp", directory)
            try {
                FileInputStream(packaged).use { input ->
                    FileOutputStream(temporary).use { output ->
                        input.copyTo(output)
                        output.fd.sync()
                    }
                }
                check(temporary.length() == packaged.length()) { "Staged executable copy is incomplete" }
                check(temporary.renameTo(destination)) { "Cannot atomically install staged executable" }
            } finally {
                temporary.delete()
            }
        }

        val header = ByteArray(4)
        FileInputStream(destination).use { input ->
            check(input.read(header) == 4 && header.contentEquals(byteArrayOf(0x7f, 0x45, 0x4c, 0x46))) {
                "Packaged helper is not a valid ELF executable: $packagedName"
            }
        }
        Os.chmod(destination.absolutePath, 0x1ed) // 0755
        check(destination.canExecute()) {
            "Staged native executable is not executable: ${destination.absolutePath}"
        }
        return destination
    }
}
