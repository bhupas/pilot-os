package dev.omalauncher.linux

import android.content.Context
import android.content.pm.PackageManager
import android.telephony.TelephonyManager
import java.io.File
import java.util.Locale

/** Arch Linux ARM's pacman-mirrorlist package lists these hosts. eu.mirror.archlinuxarm.org no longer resolves (#400). */
internal object Mirrors {
    /** A geo-IP redirector, which often lags behind: the last resort. */
    const val GEO = "mirror.archlinuxarm.org"

    val HOSTS =
        listOf(
            "dk.mirror.archlinuxarm.org",
            "fr.mirror.archlinuxarm.org",
            "de.mirror.archlinuxarm.org",
            "de3.mirror.archlinuxarm.org",
            "de4.mirror.archlinuxarm.org",
            "gr.mirror.archlinuxarm.org",
            "hu.mirror.archlinuxarm.org",
            "tw.mirror.archlinuxarm.org",
            "tw2.mirror.archlinuxarm.org",
            "ca.us.mirror.archlinuxarm.org",
            "fl.us.mirror.archlinuxarm.org",
            "mi.us.mirror.archlinuxarm.org",
            "va.us.mirror.archlinuxarm.org",
        )

    /** Hosts in lists we wrote before, gone since: still ours, dropped when the list is rewritten. */
    private val RETIRED = setOf("eu.mirror.archlinuxarm.org")

    const val PATH = "etc/pacman.d/mirrorlist"

    /** pacman's downloaded databases and their signatures. */
    const val SYNC = "var/lib/pacman/sync"

    private enum class Region { Europe, Americas, AsiaPacific }

    private val AMERICAS =
        (
            "us ca mx gt bz sv hn ni cr pa cu do ht jm pr tt bs bb br ar cl co pe ve ec bo py uy gy sr " +
                "gl ag dm gd kn lc vc aw cw sx bq"
        ).split(" ").toSet()

    private val ASIA_PACIFIC =
        (
            "cn tw hk mo jp kr kp mn vn th la kh mm my sg id ph bn tl in pk bd lk np bt mv af " +
                "au nz pg fj sb vu nc pf ws to ki fm mh pw nr tv"
        ).split(" ").toSet()

    private fun region(country: String) =
        when (country) {
            in AMERICAS -> Region.Americas
            in ASIA_PACIFIC -> Region.AsiaPacific
            else -> Region.Europe
        }

    private fun countryOf(host: String): String {
        val labels = host.split(".")
        return if (labels.getOrNull(1) == "us") "us" else labels.first().trimEnd { it.isDigit() }
    }

    /**
     * Every mirror, nearest first: those in [country] (ISO 3166, any case), then those in its region, then the
     * rest, and [GEO] last. An unknown country keeps the listed order.
     */
    fun ordered(country: String): List<String> {
        val home = country.lowercase(Locale.ROOT)
        if (home.length != 2) return HOSTS + GEO
        return HOSTS.sortedBy { host ->
            val c = countryOf(host)
            when {
                c == home -> 0
                region(c) == region(home) -> 1
                else -> 2
            }
        } + GEO
    }

    /** The phone's country, by its mobile network, then its SIM, then its locale; "" when none says. */
    fun country(context: Context): String {
        val telephony =
            context
                .takeIf { it.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) }
                ?.getSystemService(TelephonyManager::class.java)
        return listOfNotNull(telephony?.networkCountryIso, telephony?.simCountryIso, Locale.getDefault().country)
            .firstOrNull { it.length == 2 }
            .orEmpty()
    }

    fun mirrorlist(hosts: List<String>) = hosts.joinToString("") { "Server = http://$it/\$arch/\$repo\n" }

    private fun hostOf(line: String) = line.removePrefix("Server = http://").substringBefore("/\$arch/\$repo", "")

    /** Whether a mirrorlist is one the launcher wrote, any version; one the user edited is left alone. */
    fun isOurs(text: String): Boolean {
        val known = HOSTS.toSet() + GEO + RETIRED
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        return lines.isNotEmpty() &&
            lines.all { line ->
                val host = hostOf(line)
                line == "Server = http://$host/\$arch/\$repo" && host in known
            }
    }

    /**
     * [current] with the mirrors pacman's [output] names as failing moved last, or the first one if it names none,
     * so the next try starts on another mirror. Retired hosts go, and ones added since come in.
     */
    fun rotated(
        current: List<String>,
        output: List<String>,
    ): List<String> {
        val hosts = (current - RETIRED).distinct().let { it + (HOSTS - it.toSet()) }.let { if (GEO in it) it else it + GEO }
        val failed = hosts.filter { host -> output.any { "from $host" in it } }.ifEmpty { listOfNotNull(hosts.firstOrNull()) }
        return (hosts - failed.toSet()) + failed
    }

    /** Rewrites the guest's mirrorlist [rotated]; false, leaving it, if there is none or it isn't ours. */
    fun rotate(
        rootfs: File,
        output: List<String>,
    ): Boolean {
        val file = File(rootfs, PATH)
        val text = runCatching { file.readText() }.getOrNull() ?: return false
        if (!isOurs(text)) return false
        val current = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.map(::hostOf)
        file.writeText(mirrorlist(rotated(current, output)))
        return true
    }

    /**
     * Deletes the downloaded databases: a broken signature file (GPGME error: No data) failed every sync after it,
     * whatever the mirror.
     */
    fun clearSyncDatabases(rootfs: File) {
        File(rootfs, SYNC).listFiles()?.filter { it.isFile }?.forEach { it.delete() }
    }

    /** pacman prints these when it gives up downloading, before it changes anything. */
    fun downloadFailed(output: List<String>) =
        output.any { "failed to synchronize all databases" in it || "failed to retrieve some files" in it }
}
