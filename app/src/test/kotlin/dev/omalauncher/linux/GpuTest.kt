package dev.omalauncher.linux

import org.junit.Assert.assertTrue
import org.junit.Test

class GpuTest {
    @Test fun mesaBundleIsCheckedBeforeItUnpacksAndStampedAfter() {
        val script = Gpu.mesaScript()
        val hashCheck = script.indexOf("mesa-zink.tar.xz' | sha256sum -c -")
        val memberCheck = script.indexOf("! grep -Ev '^usr/local/omalauncher-mesa/'")
        val unpack = script.indexOf("tar -xJf")
        val eglCheck = script.indexOf("lib/libEGL_mesa.so' | sha256sum -c -")
        val stamp = script.indexOf("> /usr/local/omalauncher-mesa/bundle.sha256")
        assertTrue(script, hashCheck in 0 until memberCheck && memberCheck < unpack && unpack < eglCheck && eglCheck < stamp)
        // An unpacked bundle is skipped, and glvnd is pointed at it either way.
        assertTrue(script.startsWith("{ grep -qx '"))
        assertTrue(script.endsWith("> /usr/local/share/glvnd/egl_vendor.d/50_mesa.json"))
    }

    @Test fun openGlStaysOnZinkThroughThePatchedEgl() {
        assertTrue("MESA_LOADER_DRIVER_OVERRIDE=zink" in Gpu.MESA_ENV)
        assertTrue("__EGL_VENDOR_LIBRARY_FILENAMES=/usr/local/share/glvnd/egl_vendor.d/50_mesa.json" in Gpu.MESA_ENV)
    }
}
