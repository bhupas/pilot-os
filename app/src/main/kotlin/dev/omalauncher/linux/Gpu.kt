package dev.omalauncher.linux

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Opt-in GPU acceleration for Linux apps: a Mesa Vulkan driver that talks to
 * Android's own GPU device gives the guest Vulkan, and Arch's stock Mesa runs
 * OpenGL on top of it with zink. Which driver depends on the GPU ([Driver]):
 * PanVK-kbase on Mali (v10+: Pixel 7 and newer, recent MediaTek) through
 * /dev/mali0, Turnip on Qualcomm Adreno (Galaxy S, most Snapdragon phones)
 * through /dev/kgsl-3d0. Frames still reach us as wl_shm buffers
 * (MESA_VK_WSI_DEBUG=sw), so the compositor doesn't change.
 *
 * The driver is a prerelease and talks to a kernel interface that Android
 * updates can change, so it's only used after a check passes, and checked
 * again after every system update; until then apps render in software.
 */
class Gpu(
    context: Context,
    private val proot: Proot,
    /** [Pacman.lock]: installing Mesa runs pacman. */
    private val pacmanLock: Mutex,
) {
    private val prefs = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)

    /** The driver for this phone's GPU; null when there's none for it. */
    private val spec = Driver.entries.firstOrNull { File(it.device).exists() }

    /** The phone has a GPU we have a driver for. */
    val supported = spec != null

    /** The GPU family, for the settings row: "Adreno" or "Mali". */
    val family get() = spec?.family

    /** Vulkan only sees the phone's GPU driver, presenting through wl_shm; OpenGL is zink on it. */
    private val gpuEnv get() = spec?.env ?: SOFTWARE_ENV

    /** The user turned it on; it may still be inactive until [recheck] passes. */
    var wanted by mutableStateOf(prefs.getBoolean(WANTED, false))
        private set

    /** Linux apps started from now on render on the GPU. */
    var active by mutableStateOf(false)
        private set

    /** The GPU the last check found, e.g. "Mali-G715 MC7". */
    var device by mutableStateOf(prefs.getString(DEVICE, null))
        private set

    var state by mutableStateOf<JobState>(JobState.Idle)
        private set

    private val driver get() = spec?.let { File(proot.rootfs, it.path.removePrefix("/")) } ?: File("/nonexistent")

    /** What changes under the driver: the kernel and Android's own GPU driver come with system updates. */
    private val build get() = Build.FINGERPRINT + " " + System.getProperty("os.version")

    /**
     * Activates the GPU if it passed its check on this system build. After
     * a system update, rechecks it first (in the background: apps render in
     * software meanwhile) and stays off if the check fails.
     */
    suspend fun recheck() {
        // Picked on the setup screen, before there was a Linux to install it in; or never chosen either way: on by
        // default where there's a driver. A failed check turns it off for good, and so does the user, so neither repeats.
        if (supported && (prefs.getBoolean(PENDING, false) || !prefs.contains(WANTED))) {
            prefs.edit().remove(PENDING).apply()
            return turnOn()
        }
        if (!supported || !wanted || active || state is JobState.Working) return
        if (!driver.isFile) return turnOff()
        if (prefs.getString(CHECKED_BUILD, null) == build) return activate()
        Log.i(TAG, "system changed since the last GPU check, checking again")
        if (run("checking", probeScript())) activate()
    }

    /** Turns on once Linux is up and [recheck] runs: what the setup screen asks for, before Linux is installed. */
    fun turnOnWithLinux() {
        if (supported) prefs.edit().putBoolean(PENDING, true).apply()
    }

    /** Installs the driver and Mesa, then checks them; turns on only if the check passes. */
    suspend fun turnOn() {
        if (!supported || state is JobState.Working) return
        prefs.edit().putBoolean(WANTED, true).apply()
        wanted = true
        // A second pacman (an update, the packages screen) would fail on its database lock.
        state = JobState.Working("waiting", emptyList())
        if (pacmanLock.withLock { run("installing", installScript() + " && " + probeScript()) }) {
            activate()
        } else {
            // Nothing to come back to on the next start; the failure stays on screen.
            prefs.edit().putBoolean(WANTED, false).apply()
            wanted = false
        }
    }

    /** Back to software rendering for apps started from now on. The driver stays, so turning on again is quick. */
    fun turnOff() {
        prefs.edit().putBoolean(WANTED, false).remove(CHECKED_BUILD).apply()
        wanted = false
        active = false
        state = JobState.Idle
        proot.graphicsEnv = SOFTWARE_ENV
    }

    private fun activate() {
        active = true
        proot.graphicsEnv = gpuEnv
    }

    /** Runs [script]; on success remembers the build it passed on and the GPU's name from vulkaninfo. */
    private suspend fun run(
        action: String,
        script: String,
    ): Boolean =
        withContext(Dispatchers.IO) {
            state = JobState.Working(action, emptyList())
            val (ok, tail) = proot.runJob(script) { state = JobState.Working(action, it) }
            val name = tail.toList().firstNotNullOfOrNull { DEVICE_NAME.find(it)?.groupValues?.get(1) }
            Log.i(TAG, "$action: ${if (ok) "ok, $name" else "failed"}")
            if (ok) {
                device = name
                prefs.edit().putString(CHECKED_BUILD, build).putString(DEVICE, name).apply()
                state = JobState.Idle
            } else {
                state = JobState.Failed(tail.toList())
            }
            ok
        }

    /** Mesa (zink), the Vulkan loader and the probe tools from pacman; the pinned driver from its release, verified, unless it's already there. */
    private fun installScript(): String {
        val d = spec ?: return "false"
        val tmp = "/tmp/${d.path.substringAfterLast('/')}"
        return pacmanInstall(listOf("mesa", "vulkan-icd-loader", "vulkan-tools", "mesa-utils")) + " && " +
            """
            { echo '${d.sha256}  ${d.path}' | sha256sum -c - 2>/dev/null || {
            curl -fL --retry 3 -o $tmp ${d.url} &&
            echo '${d.sha256}  $tmp' | sha256sum -c - &&
            install -Dm755 $tmp ${d.path} && rm -f $tmp; }; } &&
            mkdir -p ${d.icd.substringBeforeLast('/')} &&
            printf '%s\n' '{"file_format_version":"1.0.1","ICD":{"library_path":"${d.path}","api_version":"1.4.363"}}' > ${d.icd}
            """.trimIndent().replace("\n", " ")
    }

    /** Vulkan finds the GPU through the driver, and OpenGL runs on it through zink: offscreen, no window needed. */
    private fun probeScript(): String {
        val d = spec ?: return "false"
        // Checks run while apps still render in software; that setting would win over zink.
        // One group, so a failed install before it skips it.
        return "{ unset LIBGL_ALWAYS_SOFTWARE; " + d.env.joinToString(" ") { "export $it;" } +
            " vk=$(timeout 60 vulkaninfo --summary 2>/dev/null); echo \"\$vk\" | grep -E 'deviceName|driverID';" +
            " { echo \"\$vk\" | grep -q ${d.driverId} || { echo 'Vulkan: the ${d.family} driver did not load'; false; }; } &&" +
            " { timeout 60 eglinfo -B -p surfaceless 2>/dev/null | grep 'renderer: zink' || { echo 'OpenGL: zink did not start on the GPU'; false; }; }; }"
    }

    /**
     * A GPU family's Vulkan driver: the device node that tells the phone has one, the pinned release it comes from
     * (newer ones get tested first), where it goes (outside pacman's files, so system updates never touch it), and
     * the id vulkaninfo shows for it. Order is the check order; ids and paths are on installed systems, never rename.
     */
    private enum class Driver(
        val family: String,
        val device: String,
        val url: String,
        val sha256: String,
        val path: String,
        val icd: String,
        val driverId: String,
    ) {
        /** PanVK-kbase 0.1.0 rc2, the glibc build; tested on a Pixel 9a (Mali-G715). */
        PANVK(
            "Mali",
            "/dev/mali0",
            "https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/panvk-kbase-v0.1.0-rc2/libvulkan_panfrost-glibc-aarch64.so",
            "0b8eaf709cd3559acec72b6fcf3acc24bcdb016bdc998adfedca6ff8eb60c820",
            "/usr/local/lib64/libvulkan_panfrost.so",
            "/usr/share/vulkan/icd.d/panfrost_icd.aarch64.json",
            "DRIVER_ID_MESA_PANVK",
        ),

        /** Mesa 26.3.1's Turnip built for kgsl (.github/workflows/turnip.yml); tested on a Galaxy S23 Ultra (Adreno 740). */
        TURNIP(
            "Adreno",
            "/dev/kgsl-3d0",
            "https://github.com/bhupas/pilot-os-drivers/releases/download/turnip-kgsl-mesa-26.3.1/libvulkan_freedreno_kgsl.so",
            "398781c33d015641b82eac651af919c4c9b19fcd193914228ed90ad3a680fb96",
            "/usr/local/lib64/libvulkan_freedreno_kgsl.so",
            "/usr/share/vulkan/icd.d/freedreno_kgsl_icd.aarch64.json",
            "DRIVER_ID_MESA_TURNIP",
        ),
        ;

        /**
         * Vulkan only sees this driver, and presents through wl_shm; OpenGL is zink on it.
         * One app can still opt out with `GALLIUM_DRIVER=llvmpipe app`.
         */
        val env get() = listOf("VK_ICD_FILENAMES=$icd", "MESA_VK_WSI_DEBUG=sw", "GALLIUM_DRIVER=zink")
    }

    companion object {
        private const val TAG = "gpu"
        private const val WANTED = "gpu_wanted"
        private const val CHECKED_BUILD = "gpu_checked_build"
        private const val DEVICE = "gpu_device"
        private const val PENDING = "gpu_pending_setup"

        private val DEVICE_NAME = Regex("""deviceName\s*=\s*(.+)""")

        /** Today's default: Mesa renders on the CPU (llvmpipe). */
        val SOFTWARE_ENV = listOf("LIBGL_ALWAYS_SOFTWARE=1")
    }
}
