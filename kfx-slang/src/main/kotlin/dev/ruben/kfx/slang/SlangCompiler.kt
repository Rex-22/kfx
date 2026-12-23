package dev.ruben.kfx.slang

import java.io.File
import java.io.RandomAccessFile
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile

/** The pinned version of `slangc`. It is downloaded once for each user. */
internal object SlangCompiler {
    const val VERSION = "2026.24.2"

    private class Download(val platform: String, val sha256: String)

    private fun download(): Download {
        val os = System.getProperty("os.name").lowercase()
        val isArm = System.getProperty("os.arch") in setOf("aarch64", "arm64")
        return when {
            "windows" in os && !isArm ->
                Download("windows-x86_64", "fb138ece3d9d67ecd34006a19cd08e60e089e3bbe2fab6949f6ae7f09bada757")
            "linux" in os && !isArm ->
                Download("linux-x86_64", "00176b7f3208559ef3311e69377dc79833b42916babe9ffd19b107e8f0af79cf")
            "mac" in os && isArm ->
                Download("macos-aarch64", "906075d0cf31aeb272399d423fe027d6743abe6419eab0edf1e7ce3b6f53871c")
            else -> throw ShaderException("can't be compiled: there is no Slang compiler set up for $os")
        }
    }

    /** Installs the compiler in [directory], unless it is there already, and returns the program. */
    fun install(directory: File): File {
        val home = File(directory, VERSION)
        val program = File(home, if (File.separatorChar == '\\') "bin/slangc.exe" else "bin/slangc")
        if (program.exists()) return program
        directory.mkdirs()
        // Several builds can get here at once.
        RandomAccessFile(File(directory, "$VERSION.lock"), "rw").use { lock ->
            lock.channel.lock().use { if (!program.exists()) downloadTo(home, program) }
        }
        return program
    }

    private fun downloadTo(home: File, program: File) {
        val download = download()
        val zip = File(home.path + ".zip")
        val unpacked = File(home.path + ".tmp").also { it.deleteRecursively() }
        val name = "slang-$VERSION-${download.platform}.zip"
        URI("https://github.com/shader-slang/slang/releases/download/v$VERSION/$name").toURL().openStream().use {
            Files.copy(it, zip.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        val sha256 = MessageDigest.getInstance("SHA-256").digest(zip.readBytes()).joinToString("") { "%02x".format(it) }
        if (sha256 != download.sha256) throw ShaderException("can't be compiled: $name has the wrong checksum $sha256")
        unzip(zip, unpacked)
        File(unpacked, program.relativeTo(home).path).setExecutable(true)
        Files.move(unpacked.toPath(), home.toPath(), StandardCopyOption.ATOMIC_MOVE)
        zip.delete()
    }

    private fun unzip(zip: File, directory: File) = ZipFile(zip).use { archive ->
        for (entry in archive.entries()) {
            val file = File(directory, entry.name)
            check(file.canonicalFile.startsWith(directory.canonicalFile)) { "${entry.name} is outside of the archive" }
            if (entry.isDirectory) {
                file.mkdirs()
            } else {
                file.parentFile.mkdirs()
                archive.getInputStream(entry).use { Files.copy(it, file.toPath()) }
            }
        }
    }
}
