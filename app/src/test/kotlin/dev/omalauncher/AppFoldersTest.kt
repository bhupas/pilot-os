package dev.omalauncher

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppFoldersTest {
    private val games = AppFolder("Games", listOf("a", "b"))

    @Test fun addingMovesAnAppOutOfItsOtherFolder() {
        val d = FolderData(listOf(games, AppFolder("Social", listOf("c")))).add(listOf("b"), "social")
        assertEquals(listOf(AppFolder("Games", listOf("a")), AppFolder("Social", listOf("c", "b"))), d.folders)
    }

    @Test fun addingToANewNameMakesAFolder() {
        assertEquals(AppFolder("Work", listOf("x")), FolderData(listOf(games)).add(listOf("x"), " Work ").folders.last())
    }

    @Test fun removingTakesAnAppOut() {
        assertEquals(listOf(AppFolder("Games", listOf("b"))), FolderData(listOf(games)).remove(listOf("a")).folders)
    }

    @Test fun anEmptiedFolderGoes() {
        assertEquals(emptyList<AppFolder>(), FolderData(listOf(AppFolder("One", listOf("a")))).remove(listOf("a")).folders)
    }

    @Test fun renamingIntoAnotherMerges() {
        val d = FolderData(listOf(games, AppFolder("Play", listOf("c")))).rename("play", "games")
        assertEquals(listOf(AppFolder("Games", listOf("a", "b", "c"))), d.folders)
    }

    @Test fun deletingAFolderWhateverItsCase() {
        assertEquals(emptyList<AppFolder>(), FolderData(listOf(games)).delete("GAMES").folders)
    }

    @Test fun aPickedIconStaysThroughARename() {
        val d = FolderData(listOf(games)).withIcon("games", "star").rename("Games", "Play")
        assertEquals(AppFolder("Play", listOf("a", "b"), "star"), d.folders.single())
        assertNull(d.withIcon("Play", "no such icon").folders.single().icon)
    }

    @Test fun theIconFollowsTheNameUntilOneIsPicked() {
        assertEquals("games", games.shownIcon)
        assertEquals("work", AppFolder("Productivity", emptyList()).shownIcon)
        assertEquals("folder", AppFolder("Stuff", emptyList()).shownIcon)
        assertEquals("music", AppFolder("Stuff", emptyList(), "music").shownIcon)
    }

    @Test fun sortingNeedsTwoForANewFolder() {
        val d = FolderData(listOf(games)).autoSorted(listOf("c" to "Games", "d" to "Money", "e" to "Music", "f" to "Music", "g" to null))
        assertEquals(listOf(AppFolder("Games", listOf("a", "b", "c")), AppFolder("Music", listOf("e", "f"))), d.folders)
    }

    @Test fun sortingLeavesPlacedAppsAlone() {
        val d = FolderData(listOf(AppFolder("Mine", listOf("a")))).autoSorted(listOf("a" to "Games", "b" to "Games"))
        assertEquals(listOf(AppFolder("Mine", listOf("a"))), d.folders)
    }

    @Test fun namesSayMoreThanCategories() {
        assertEquals("AI", autoFolder("ChatGPT", "com.openai.chatgpt", ApplicationInfo.CATEGORY_PRODUCTIVITY, false))
        assertEquals("Money", autoFolder("Danske Mobilbank", "com.danskebank.mobilebank3.dk", -1, false))
        assertEquals("Music", autoFolder("YouTube Music", "com.google.android.apps.youtube.music", ApplicationInfo.CATEGORY_AUDIO, false))
        assertEquals("Internet", autoFolder("Chrome", "com.android.chrome", -1, false))
    }

    @Test fun thenThePlayCategoryThenTheSystem() {
        assertEquals("Games", autoFolder("Wordle", "com.nyt.wordle", ApplicationInfo.CATEGORY_GAME, false))
        assertEquals("Tools", autoFolder("Galaxy Wearable", "com.samsung.android.app.watchmanager", -1, true))
        assertNull(autoFolder("Some app", "com.example.thing", -1, false))
    }
}
