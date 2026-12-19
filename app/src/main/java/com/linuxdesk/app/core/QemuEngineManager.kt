package com.linuxdesk.app.core

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.FileOutputStream
import java.io.IOException

data class VmLaunchConfig(
    val vmId: String,
    val name: String,
    val isoUri: Uri?,
    val ramMb: Int,
    val cpuCores: Int,
    val diskGb: Int,
    val useArm64Target: Boolean = true,
    val enableVirgl: Boolean = true,
    val vncPort: Int = 1 // 5900 + 1 = 5901
)

class QemuEngineManager(private val context: Context) {

    private var activeProcess: Process? = null
    private var isoPfd: ParcelFileDescriptor? = null

    private val _engineLogs = MutableStateFlow("جاهز لتهيئة بيئة المحاكاة...")
    val engineLogs: StateFlow<String> = _engineLogs

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning

    private val nativeDir: File
        get() = File(context.applicationInfo.nativeLibraryDir)

    private val vmStorageDir: File
        get() = File(context.filesDir, "vms").apply { mkdirs() }

    private val qemuPackagesDir: File
        get() = File(context.filesDir, "qemu_packages")

    private fun findExtractedQemuBinary(useArm64: Boolean): File? {
        if (!qemuPackagesDir.exists()) return null
        val candidates = if (useArm64) {
            listOf("qemu-system-aarch64", "libqemu-system-aarch64.so")
        } else {
            listOf("qemu-system-x86_64", "libqemu-system-x86_64.so")
        }
        return qemuPackagesDir.walkTopDown().firstOrNull { file ->
            file.isFile && file.name in candidates
        }?.also { it.setExecutable(true, false) }
    }

    private fun findExtractedBios(useArm64: Boolean): File? {
        if (!qemuPackagesDir.exists()) return null
        val targetName = if (useArm64) "edk2-aarch64-code.fd" else "edk2-x86_64-code.fd"
        return qemuPackagesDir.walkTopDown().firstOrNull { it.isFile && it.name == targetName }
    }

    private fun buildLdLibraryPath(): String {
        val paths = mutableListOf(nativeDir.absolutePath)
        if (qemuPackagesDir.exists()) {
            qemuPackagesDir.walkTopDown()
                .filter { it.isDirectory && (it.name == "lib" || it.name == "libs") }
                .forEach { paths.add(it.absolutePath) }
        }
        return paths.distinct().joinToString(":")
    }

    fun isQemuBinaryInstalled(useArm64: Boolean = true): Boolean {
        if (findExtractedQemuBinary(useArm64) != null) return true
        val binName = if (useArm64) "libqemu-system-aarch64.so" else "libqemu-system-x86_64.so"
        val binFile = File(nativeDir, binName)
        return binFile.exists() && binFile.canExecute()
    }

    suspend fun prepareVirtualDisk(vmId: String, diskGb: Int): File = withContext(Dispatchers.IO) {
        val diskFile = File(vmStorageDir, "${vmId}_disk.qcow2")
        if (!diskFile.exists()) {
            val qemuImg = File(nativeDir, "libqemu-img.so")
            if (qemuImg.exists()) {
                val cmd = listOf(
                    qemuImg.absolutePath,
                    "create",
                    "-f",
                    "qcow2",
                    diskFile.absolutePath,
                    "${diskGb}G"
                )
                ProcessBuilder(cmd).redirectErrorStream(true).start().waitFor()
            } else {
                // Create placeholder metadata file until native binaries are bundled
                diskFile.writeText("QCOW2_PLACEHOLDER_${diskGb}G")
            }
        }
        diskFile
    }

           private fun materializeIsoToCache(vmId: String, isoUri: Uri?): File? {
        if (isoUri == null) return null
        return try {
            val isoDir = File(context.cacheDir, "iso_mounts").apply { mkdirs() }
            val outFile = File(isoDir, "${vmId}_boot.iso")
            context.contentResolver.openInputStream(isoUri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            } ?: return null
            if (outFile.exists() && outFile.length() > 0L) outFile else null
        } catch (_: Exception) {
            null
        }
    }

    suspend fun startVm(config: VmLaunchConfig) = withContext(Dispatchers.IO) {
        if (_isRunning.value) return@withContext

        val binName = if (config.useArm64Target) {
            "libqemu-system-aarch64.so"
        } else {
            "libqemu-system-x86_64.so"
        }

        val qemuBin = findExtractedQemuBinary(config.useArm64Target) ?: File(nativeDir, binName)
        val diskFile = prepareVirtualDisk(config.vmId, config.diskGb)
        val isoFile = materializeIsoToCache(config.vmId, config.isoUri)

        if (!qemuBin.exists() || !qemuBin.canExecute()) {
            _isRunning.value = false
            _engineLogs.value = buildString {
                appendLine("Start failed: QEMU binary missing or not executable (${qemuBin.absolutePath})")
                appendLine("Disk: ${diskFile.name} | ISO: ${isoFile?.name ?: "none"}")
                append(buildPreviewCommand(config, diskFile.absolutePath))
            }
            return@withContext
        }

        val cmd = mutableListOf(
            qemuBin.absolutePath,
            "-m", "${config.ramMb}M",
            "-smp", "${config.cpuCores}",
            "-drive", "file=${diskFile.absolutePath},if=virtio,format=qcow2",
            "-vnc", "127.0.0.1:${config.vncPort}",
            "-netdev", "user,id=net0",
            "-device", "virtio-net-pci,netdev=net0"
        )

        if (config.useArm64Target) {
            cmd.addAll(listOf("-M", "virt", "-cpu", "cortex-a76"))
        } else {
            cmd.addAll(listOf("-M", "q35", "-cpu", "max"))
        }

        if (isoFile != null) {
            cmd.addAll(listOf("-cdrom", isoFile.absolutePath, "-boot", "d"))
        }

        _isRunning.value = true
        _engineLogs.value = "Starting QEMU:\n${cmd.joinToString(" ")}"

        try {
            val process = ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .start()
            activeProcess = process

            val logBuilder = StringBuilder(_engineLogs.value).append("\n")
            BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    logBuilder.appendLine(line)
                    _engineLogs.value = logBuilder.toString().takeLast(4000)
                }
            }

            val exitCode = process.waitFor()
            _engineLogs.value = "${_engineLogs.value}\nQEMU exited with code: $exitCode"
        } catch (e: IOException) {
            _engineLogs.value = "${_engineLogs.value}\nExecution/permission error (IOException): ${e.message}"
        } catch (e: Exception) {
            _engineLogs.value = "${_engineLogs.value}\nUnexpected error: ${e.message}"
        } finally {
            try {
                isoPfd?.close()
            } catch (_: Exception) {
            }
            isoPfd = null
            activeProcess = null
            _isRunning.value = false
        }
    }

    fun stopVm() {
        try {
            activeProcess?.destroyForcibly()
        } catch (_: Exception) {
        }
        activeProcess = null
        try {
            isoPfd?.close()
        } catch (_: Exception) {
        }
        isoPfd = null
        _isRunning.value = false
    }
}

