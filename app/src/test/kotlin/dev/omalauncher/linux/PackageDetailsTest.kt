package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PackageDetailsTest {
    private val si =
        """
        Repository      : extra
        Name            : btop
        Version         : 1.4.0-1
        Description     : A monitor of system resources, bpytop ported to C++
        Architecture    : aarch64
        URL             : https://github.com/aristocratos/btop
        Licenses        : Apache-2.0
        Groups          : None
        Provides        : None
        Depends On      : gcc-libs  glibc>=2.38
        Optional Deps   : rocm-smi-lib: AMD GPU support
                          libnvidia-ml: NVIDIA GPU support
        Conflicts With  : None
        Download Size   : 412.33 KiB
        Installed Size  : 1234.56 KiB
        Validated By    : MD5 Sum  SHA-256 Sum  Signature

        Repository      : mine
        Name            : btop
        Version         : 9.9.9-1
        """.trimIndent()

    /** `-Si` prints an entry per repo that has the package; the first is pacman's pick. */
    @Test fun repoEntry() {
        val d = pacmanDetails(parsePacmanInfo(si))
        assertEquals("btop", d.name)
        assertEquals("1.4.0-1", d.version)
        assertEquals("extra", d.repo)
        assertEquals("https://github.com/aristocratos/btop", d.url)
        assertEquals(listOf("Apache-2.0"), d.licenses)
        assertEquals(listOf("gcc-libs", "glibc"), d.depends)
        assertEquals("412.33 KiB", d.downloadSize)
        assertEquals("1234.56 KiB", d.installedSize)
    }

    @Test fun indentedLinesContinueTheValue() {
        assertEquals("rocm-smi-lib: AMD GPU support\nlibnvidia-ml: NVIDIA GPU support", parsePacmanInfo(si)["Optional Deps"])
    }

    /** `-Qi` of a package from no repo: no Repository line, and "None" for what's empty. */
    @Test fun installedEntry() {
        val qi =
            """
            Name            : my-tool
            Version         : 0.1-1
            Description     : None
            URL             : None
            Licenses        : MIT  custom:extra
            Depends On      : None
            Installed Size  : 20.00 KiB
            """.trimIndent()
        val d = pacmanDetails(parsePacmanInfo("\n" + qi))
        assertNull(d.repo)
        assertEquals("", d.description)
        assertEquals("", d.url)
        assertEquals(listOf("MIT", "custom:extra"), d.licenses)
        assertEquals(emptyList<String>(), d.depends)
        assertNull(d.downloadSize)
        assertEquals("20.00 KiB", d.installedSize)
    }

    @Test fun nothingFound() = assertEquals(emptyMap<String, String>(), parsePacmanInfo(""))

    @Test fun aurInfo() {
        val body =
            """
            {"resultcount":1,"type":"multiinfo","version":5,"results":[{
              "Name":"yay-bin","Version":"12.4.2-1","Description":null,"URL":"https://github.com/Jguer/yay",
              "NumVotes":512,"Popularity":12.345678,"OutOfDate":null,"LastModified":1718000000,
              "License":["GPL-3.0-or-later"],"Depends":["pacman>6.1","git"]
            }]}
            """.trimIndent()
        val d = Aur.parseInfo(body)!!
        assertEquals("yay-bin", d.name)
        assertEquals("12.4.2-1", d.version)
        assertEquals("", d.description)
        assertEquals(AUR, d.repo)
        assertEquals("https://github.com/Jguer/yay", d.url)
        assertEquals(listOf("GPL-3.0-or-later"), d.licenses)
        assertEquals(listOf("pacman", "git"), d.depends)
        assertEquals(512, d.votes)
        assertEquals(12.345678, d.popularity!!, 1e-9)
        assertEquals(1718000000L, d.lastModified)
    }

    @Test fun aurHasNoSuchPackage() = assertNull(Aur.parseInfo("""{"resultcount":0,"type":"multiinfo","version":5,"results":[]}"""))

    @Test(expected = IllegalStateException::class)
    fun aurError() {
        Aur.parseInfo("""{"error":"Incorrect request type specified.","resultcount":0,"results":[],"type":"error","version":5}""")
    }
}
