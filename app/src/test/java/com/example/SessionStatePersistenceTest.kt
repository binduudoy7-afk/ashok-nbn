package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppStateStore
import com.example.data.PersistedUiState
import com.example.ui.screens.GroupDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SessionStatePersistenceTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("imusic_session_state", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun `playback state round trips across fresh AppStateStore instances`() {
        val writer = AppStateStore(context)
        writer.savePlaybackState(
            songId = 42L,
            queueIds = listOf(10L, 42L, 99L, 105L),
            positionMs = 83_450L,
            repeatMode = "SHUFFLE",
            deepFieldPreset = "BASS",
            commitSync = true
        )

        val reader = AppStateStore(context)
        val restored = reader.loadPlaybackState()

        assertEquals(42L, restored.songId)
        assertEquals(listOf(10L, 42L, 99L, 105L), restored.queueIds)
        assertEquals(83_450L, restored.positionMs)
        assertEquals("SHUFFLE", restored.repeatMode)
        assertEquals("BASS", restored.deepFieldPreset)
    }

    @Test
    fun `service playback song and position update preserves queue and settings`() {
        val writer = AppStateStore(context)
        writer.savePlaybackState(
            songId = 10L,
            queueIds = listOf(10L, 20L, 30L),
            positionMs = 15_000L,
            repeatMode = "ONE",
            deepFieldPreset = "VOCAL",
            commitSync = true
        )

        val serviceStore = AppStateStore(context)
        serviceStore.savePlaybackSongAndPosition(
            songId = 20L,
            positionMs = 64_120L,
            commitSync = true
        )

        val reader = AppStateStore(context)
        val restored = reader.loadPlaybackState()
        assertEquals(20L, restored.songId)
        assertEquals(listOf(10L, 20L, 30L), restored.queueIds)
        assertEquals(64_120L, restored.positionMs)
        assertEquals("ONE", restored.repeatMode)
        assertEquals("VOCAL", restored.deepFieldPreset)
    }

    @Test
    fun `ui state with all GroupDestination types and scroll offsets round trips accurately`() {
        val fullStack = listOf(
            GroupDestination.RecentlyPlayed,
            GroupDestination.RecentlyAdded,
            GroupDestination.FolderList,
            GroupDestination.FolderSongs("Downloads"),
            GroupDestination.Favorites,
            GroupDestination.PlaylistSongs(7L, "Late Night Mix"),
            GroupDestination.ArtistSongs("Ed Sheeran"),
            GroupDestination.AlbumSongs("Divide")
        )
        val tabScrolls = mapOf(
            0 to (2 to 18),
            1 to (24 to 112),
            2 to (5 to 40),
            3 to (9 to 64)
        )
        val groupScrolls = mapOf(
            AppStateStore.groupKey(GroupDestination.FolderList) to (3 to 20),
            AppStateStore.groupKey(GroupDestination.FolderSongs("Downloads")) to (11 to 85),
            AppStateStore.groupKey(GroupDestination.PlaylistSongs(7L, "Late Night Mix")) to (4 to 0)
        )

        val writer = AppStateStore(context)
        writer.saveUiState(
            PersistedUiState(
                selectedLibraryTab = 2,
                groupStack = fullStack,
                showSearch = true,
                searchQuery = "Supermarket",
                showNowPlaying = true,
                nowPlayingPage = 1,
                tabScrollPositions = tabScrolls,
                groupScrollPositions = groupScrolls
            ),
            commitSync = true
        )

        val reader = AppStateStore(context)
        val restored = reader.loadUiState()

        assertEquals(2, restored.selectedLibraryTab)
        assertEquals(fullStack, restored.groupStack)
        assertTrue(restored.showSearch)
        assertEquals("Supermarket", restored.searchQuery)
        assertTrue(restored.showNowPlaying)
        assertEquals(1, restored.nowPlayingPage)
        assertEquals(tabScrolls, restored.tabScrollPositions)
        assertEquals(groupScrolls, restored.groupScrollPositions)
    }

    @Test
    fun `clearing playback song id returns null songId without crashing`() {
        val store = AppStateStore(context)
        store.savePlaybackState(
            songId = 55L,
            queueIds = listOf(55L),
            positionMs = 1200L,
            repeatMode = "ALL",
            deepFieldPreset = "OFF",
            commitSync = true
        )
        store.savePlaybackState(
            songId = null,
            queueIds = emptyList(),
            positionMs = 0L,
            repeatMode = "ALL",
            deepFieldPreset = "OFF",
            commitSync = true
        )

        val reloaded = AppStateStore(context).loadPlaybackState()
        assertNull(reloaded.songId)
        assertTrue(reloaded.queueIds.isEmpty())
        assertEquals(0L, reloaded.positionMs)
    }
}
