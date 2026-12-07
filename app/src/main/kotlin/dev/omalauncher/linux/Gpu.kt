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
 * Android's own GPU device gives the guest Vulkan, and a patched Mesa from the
 * APK runs OpenGL on top of it with zink ([MESA_ENV]): Arch's stock EGL drops
 * zink on a compositor that only offers wl_shm, and windowed OpenGL apps stay
 * black. Which driver depends on the GPU ([Driver]):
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
    private val context: Context,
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

    private val driver get() = spec?.let { guestFile(it.path) } ?: File("/nonexistent")

    private fun guestFile(path: String) = File(proot.rootfs, path.removePrefix("/"))

    /** Puts the APK's patched Mesa where [mesaScript] unpacks it from; if that fails, so does the script's check. */
    private suspend fun stageMesaBundle() =
        withContext(Dispatchers.IO) {
            runCatching {
                val dest = guestFile(MESA_BUNDLE)
                dest.parentFile?.mkdirs()
                context.assets.open("mesa-zink/mesa-zink.tar.xz").use { src -> dest.outputStream().use { src.copyTo(it) } }
            }.onFailure { Log.w(TAG, "can't stage the patched Mesa", it) }
        }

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
        val mesaCurrent = runCatching { guestFile(MESA_STAMP).readText().trim() }.getOrNull() == MESA_SHA256
        if (mesaCurrent && prefs.getString(CHECKED_BUILD, null) == build) return activate()
        val ok =
            if (mesaCurrent) {
                Log.i(TAG, "system changed since the last GPU check, checking again")
                run("checking", probeScript())
            } else {
                // The env names this APK's Mesa, so it goes in first; with it the driver this APK pins, if that changed too.
                Log.i(TAG, "the patched Mesa changed, installing it and checking again")
                stageMesaBundle()
                run("installing", fetchScript() + " && " + mesaScript() + " && " + probeScript())
            }
        if (ok) activate()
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
        stageMesaBundle()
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

    /** Mesa (its libraries serve the patched one too), the Vulkan loader and the probe tools from pacman; then the driver and the patched Mesa. */
    private fun installScript(): String =
        pacmanInstall(listOf("mesa", "vulkan-icd-loader", "vulkan-tools", "mesa-utils")) + " && " + fetchScript() + " && " + mesaScript()

    /** The pinned driver from its release, verified, unless it's already there. */
    private fun fetchScript(): String {
        val d = spec ?: return "false"
        val tmp = "/tmp/${d.path.substringAfterLast('/')}"
        return """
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
        /** PanVK-kbase 26.3.1, the glibc build. Mesa 26's zink needs its VK_EXT_robustness2, which 0.1.0 rc2 lacked. */
        PANVK(
            "Mali",
            "/dev/mali0",
            "https://github.com/zenithblue-oss/panvk-kbase-android/releases/download/panvk-kbase-v26.3.1/libvulkan_panfrost-glibc-aarch64.so",
            "063bcf0cacd6605458f01530e7fc4f4de43cda7d7a995d9518e1a6e38f5d0db6",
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
         * Vulkan only sees this driver, and presents through wl_shm; OpenGL is zink on it, through the patched Mesa.
         * One app goes back to Arch's Mesa with `env -u MESA_LOADER_DRIVER_OVERRIDE -u LIBGL_DRIVERS_PATH
         * -u __EGL_VENDOR_LIBRARY_FILENAMES app` (OpenGL in windows is black there), and to the CPU with
         * `GALLIUM_DRIVER=llvmpipe` added.
         */
        val env get() = listOf("VK_ICD_FILENAMES=$icd", "MESA_VK_WSI_DEBUG=sw") + MESA_ENV
    }

    companion object {
        private const val TAG = "gpu"
        private const val WANTED = "gpu_wanted"
        private const val CHECKED_BUILD = "gpu_checked_build"
        private const val DEVICE = "gpu_device"
        private const val PENDING = "gpu_pending_setup"

        private val DEVICE_NAME = Regex("""deviceName\s*=\s*(.+)""")

        /**
         * Upstream Omalauncher's OpenGL bundle: Mesa 26.2.4 with scripts/mesa's patches, built by
         * scripts/mesa/build-aarch64.sh, which bakes in the prefix's name. Outside the default search paths, so
         * software rendering keeps Arch's Mesa.
         */
        private const val MESA_PREFIX = "/usr/local/omalauncher-mesa"
        private const val MESA_BUNDLE = "/usr/local/share/pilot-os/mesa-zink.tar.xz"
        private const val MESA_SHA256 = "2f9a58343997e972bd2c82bb78c6a30fbbda342ac3e0df4ad148732ced541f93"
        private const val MESA_EGL_SHA256 = "bf9ea007f4babd55c86cfe87e8fd7b0cfa47e78fc34aa89b72fa60c7b84837e9"
        private const val MESA_EGL_JSON = "/usr/local/share/glvnd/egl_vendor.d/50_mesa.json"

        /** [MESA_SHA256] once that archive is unpacked: zink lives in libgallium, so libEGL's hash can't tell bundles apart. */
        private const val MESA_STAMP = "$MESA_PREFIX/bundle.sha256"

        /**
         * EGL loads only the patched Mesa, whose Wayland platform keeps zink when the DRM path fails (it always does
         * here: no wl_drm, no dmabuf) and presents through Vulkan's wl_shm copy. Stock Mesa falls back to its
         * software loader there, where zink's frames never reach the window.
         */
        internal val MESA_ENV =
            listOf(
                "MESA_LOADER_DRIVER_OVERRIDE=zink",
                "GALLIUM_DRIVER=zink",
                "LIBGL_DRIVERS_PATH=$MESA_PREFIX/lib/dri",
                "__EGL_VENDOR_LIBRARY_FILENAMES=$MESA_EGL_JSON",
            )

        /**
         * Unpacks the staged bundle unless that archive already is: checks its hash first, refuses a member outside
         * [MESA_PREFIX], checks libEGL after; then names that libEGL to glvnd. Arch's tar is GNU tar, which strips a
         * leading slash (it has no --no-absolute-names).
         */
        internal fun mesaScript(): String {
            val list = "/tmp/pilot-os-mesa.list"
            val json = """{"file_format_version":"1.0.0","ICD":{"library_path":"$MESA_PREFIX/lib/libEGL_mesa.so"}}"""
            val unpack =
                "echo '$MESA_SHA256  $MESA_BUNDLE' | sha256sum -c - && tar -tJf $MESA_BUNDLE > $list && " +
                    "! grep -Ev '^${MESA_PREFIX.removePrefix("/")}/' $list && ! grep -E '(^/|\\.\\.)' $list && " +
                    "tar -xJf $MESA_BUNDLE -C / && echo '$MESA_EGL_SHA256  $MESA_PREFIX/lib/libEGL_mesa.so' | sha256sum -c - && " +
                    "echo '$MESA_SHA256' > $MESA_STAMP"
            return "{ grep -qx '$MESA_SHA256' $MESA_STAMP 2>/dev/null || { $unpack; }; } && rm -f $MESA_BUNDLE $list && " +
                "mkdir -p ${MESA_EGL_JSON.substringBeforeLast('/')} && printf '%s\\n' '$json' > $MESA_EGL_JSON"
        }

        /** Today's default: Mesa renders on the CPU (llvmpipe). */
        val SOFTWARE_ENV = listOf("LIBGL_ALWAYS_SOFTWARE=1")
    }
}
