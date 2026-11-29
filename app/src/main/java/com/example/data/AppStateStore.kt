package com.example.data

import android.content.Context
import com.example.ui.screens.GroupDestination
import org.json.JSONArray
import org.json.JSONObject

data class PersistedPlaybackState(
    val songId: Long? = null,
    val queueIds: List<Long> = emptyList(),
    val positionMs: Long = 0L,
    val repeatMode: String = "ALL",
    val deepFieldPreset: String = "SURROUND"
)

data class PersistedUiState(
    val selectedLibraryTab: Int = 0,
    val groupStack: List<GroupDestination> = emptyList(),
    val showSearch: Boolean = false,
    val searchQuery: String = "",
    val showNowPlaying: Boolean = false,
    val nowPlayingPage: Int = 0,
    val tabScrollPositions: Map<Int, Pair<Int, Int>> = emptyMap(),
    val groupScrollPositions: Map<String, Pair<Int, Int>> = emptyMap()
)

class AppStateStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadPlaybackState(): PersistedPlaybackState {
        val songId = if (prefs.contains(KEY_SONG_ID)) {
            prefs.getLong(KEY_SONG_ID, -1L).takeIf { it > 0L }
        } else {
            null
        }
        val queueStr = prefs.getString(KEY_QUEUE_IDS, "").orEmpty()
        val queueIds = if (queueStr.isBlank()) {
            emptyList()
        } else {
            queueStr.split(",").mapNotNull { it.toLongOrNull() }
        }
        val positionMs = prefs.getLong(KEY_POSITION_MS, 0L).coerceAtLeast(0L)
        val repeatMode = prefs.getString(KEY_REPEAT_MODE, "ALL") ?: "ALL"
        val deepField = prefs.getString(KEY_DEEPFIELD, "SURROUND") ?: "SURROUND"
        return PersistedPlaybackState(
            songId = songId,
            queueIds = queueIds,
            positionMs = positionMs,
            repeatMode = repeatMode,
            deepFieldPreset = deepField
        )
    }

    fun savePlaybackState(
        songId: Long?,
        queueIds: List<Long>,
        positionMs: Long,
        repeatMode: String,
        deepFieldPreset: String,
        commitSync: Boolean = false
    ) {
        val editor = prefs.edit()
        if (songId != null && songId > 0L) {
            editor.putLong(KEY_SONG_ID, songId)
        } else {
            editor.remove(KEY_SONG_ID)
        }
        editor.putString(KEY_QUEUE_IDS, queueIds.joinToString(","))
        editor.putLong(KEY_POSITION_MS, positionMs.coerceAtLeast(0L))
        editor.putString(KEY_REPEAT_MODE, repeatMode)
        editor.putString(KEY_DEEPFIELD, deepFieldPreset)
        if (commitSync) editor.commit() else editor.apply()
    }

    fun savePlaybackPositionOnly(positionMs: Long, commitSync: Boolean = false) {
        val editor = prefs.edit().putLong(KEY_POSITION_MS, positionMs.coerceAtLeast(0L))
        if (commitSync) editor.commit() else editor.apply()
    }

    fun savePlaybackSongAndPosition(songId: Long?, positionMs: Long, commitSync: Boolean = false) {
        val editor = prefs.edit().putLong(KEY_POSITION_MS, positionMs.coerceAtLeast(0L))
        if (songId != null && songId > 0L) {
            editor.putLong(KEY_SONG_ID, songId)
        }
        if (commitSync) editor.commit() else editor.apply()
    }

    fun loadUiState(): PersistedUiState {
        val tab = prefs.getInt(KEY_LIBRARY_TAB, 0).coerceIn(0, 3)
        val showSearch = prefs.getBoolean(KEY_SHOW_SEARCH, false)
        val searchQuery = prefs.getString(KEY_SEARCH_QUERY, "") ?: ""
        val showNowPlaying = prefs.getBoolean(KEY_SHOW_NOW_PLAYING, false)
        val nowPlayingPage = prefs.getInt(KEY_NOW_PLAYING_PAGE, 0).coerceIn(0, 1)
        val groupStack = decodeGroupStack(prefs.getString(KEY_GROUP_STACK, "[]").orEmpty())
        val tabScrolls = decodeTabScrolls(prefs.getString(KEY_TAB_SCROLLS, "{}").orEmpty())
        val groupScrolls = decodeGroupScrolls(prefs.getString(KEY_GROUP_SCROLLS, "{}").orEmpty())

        return PersistedUiState(
            selectedLibraryTab = tab,
            groupStack = groupStack,
            showSearch = showSearch,
            searchQuery = searchQuery,
            showNowPlaying = showNowPlaying,
            nowPlayingPage = nowPlayingPage,
            tabScrollPositions = tabScrolls,
            groupScrollPositions = groupScrolls
        )
    }

    fun saveUiState(state: PersistedUiState, commitSync: Boolean = false) {
        val editor = prefs.edit()
            .putInt(KEY_LIBRARY_TAB, state.selectedLibraryTab.coerceIn(0, 3))
            .putString(KEY_GROUP_STACK, encodeGroupStack(state.groupStack))
            .putBoolean(KEY_SHOW_SEARCH, state.showSearch)
            .putString(KEY_SEARCH_QUERY, state.searchQuery)
            .putBoolean(KEY_SHOW_NOW_PLAYING, state.showNowPlaying)
            .putInt(KEY_NOW_PLAYING_PAGE, state.nowPlayingPage.coerceIn(0, 1))
            .putString(KEY_TAB_SCROLLS, encodeTabScrolls(state.tabScrollPositions))
            .putString(KEY_GROUP_SCROLLS, encodeGroupScrolls(state.groupScrollPositions))
        if (commitSync) editor.commit() else editor.apply()
    }

    companion object {
        private const val PREFS_NAME = "imusic_session_state"
        private const val KEY_SONG_ID = "playback_song_id"
        private const val KEY_QUEUE_IDS = "playback_queue_ids"
        private const val KEY_POSITION_MS = "playback_position_ms"
        private const val KEY_REPEAT_MODE = "playback_repeat_mode"
        private const val KEY_DEEPFIELD = "playback_deepfield"

        private const val KEY_LIBRARY_TAB = "ui_library_tab"
        private const val KEY_GROUP_STACK = "ui_group_stack"
        private const val KEY_SHOW_SEARCH = "ui_show_search"
        private const val KEY_SEARCH_QUERY = "ui_search_query"
        private const val KEY_SHOW_NOW_PLAYING = "ui_show_now_playing"
        private const val KEY_NOW_PLAYING_PAGE = "ui_now_playing_page"
        private const val KEY_TAB_SCROLLS = "ui_tab_scrolls"
        private const val KEY_GROUP_SCROLLS = "ui_group_scrolls"

        fun groupKey(dest: GroupDestination): String = when (dest) {
            is GroupDestination.RecentlyPlayed -> "recently_played"
            is GroupDestination.RecentlyAdded -> "recently_added"
            is GroupDestination.FolderList -> "folder_list"
            is GroupDestination.FolderSongs -> "folder:${dest.folderName}"
            is GroupDestination.Favorites -> "favorites"
            is GroupDestination.PlaylistSongs -> "playlist:${dest.playlistId}:${dest.playlistName}"
            is GroupDestination.ArtistSongs -> "artist:${dest.artistName}"
            is GroupDestination.AlbumSongs -> "album:${dest.albumName}"
        }

        private fun encodeGroupStack(stack: List<GroupDestination>): String {
            val arr = JSONArray()
            stack.forEach { dest ->
                val obj = JSONObject()
                when (dest) {
                    is GroupDestination.RecentlyPlayed -> obj.put("type", "recently_played")
                    is GroupDestination.RecentlyAdded -> obj.put("type", "recently_added")
                    is GroupDestination.FolderList -> obj.put("type", "folder_list")
                    is GroupDestination.FolderSongs -> {
                        obj.put("type", "folder_songs")
                        obj.put("folder", dest.folderName)
                    }
                    is GroupDestination.Favorites -> obj.put("type", "favorites")
                    is GroupDestination.PlaylistSongs -> {
                        obj.put("type", "playlist_songs")
                        obj.put("id", dest.playlistId)
                        obj.put("name", dest.playlistName)
                    }
                    is GroupDestination.ArtistSongs -> {
                        obj.put("type", "artist_songs")
                        obj.put("artist", dest.artistName)
                    }
                    is GroupDestination.AlbumSongs -> {
                        obj.put("type", "album_songs")
                        obj.put("album", dest.albumName)
                    }
                }
                arr.put(obj)
            }
            return arr.toString()
        }

        private fun decodeGroupStack(json: String): List<GroupDestination> {
            val out = mutableListOf<GroupDestination>()
            val arr = runCatching { JSONArray(json) }.getOrNull() ?: return out
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                when (obj.optString("type")) {
                    "recently_played" -> out.add(GroupDestination.RecentlyPlayed)
                    "recently_added" -> out.add(GroupDestination.RecentlyAdded)
                    "folder_list" -> out.add(GroupDestination.FolderList)
                    "folder_songs" -> {
                        val folder = obj.optString("folder")
                        if (folder.isNotEmpty()) out.add(GroupDestination.FolderSongs(folder))
                    }
                    "favorites" -> out.add(GroupDestination.Favorites)
                    "playlist_songs" -> {
                        val id = obj.optLong("id", -1L)
                        val name = obj.optString("name")
                        if (id > 0L && name.isNotEmpty()) {
                            out.add(GroupDestination.PlaylistSongs(id, name))
                        }
                    }
                    "artist_songs" -> {
                        val artist = obj.optString("artist")
                        if (artist.isNotEmpty()) out.add(GroupDestination.ArtistSongs(artist))
                    }
                    "album_songs" -> {
                        val album = obj.optString("album")
                        if (album.isNotEmpty()) out.add(GroupDestination.AlbumSongs(album))
                    }
                }
            }
            return out
        }

        private fun encodeTabScrolls(map: Map<Int, Pair<Int, Int>>): String {
            val obj = JSONObject()
            map.forEach { (tab, pos) ->
                obj.put(tab.toString(), JSONArray().put(pos.first).put(pos.second))
            }
            return obj.toString()
        }

        private fun decodeTabScrolls(json: String): Map<Int, Pair<Int, Int>> {
            val out = mutableMapOf<Int, Pair<Int, Int>>()
            val obj = runCatching { JSONObject(json) }.getOrNull() ?: return out
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val tab = k.toIntOrNull() ?: continue
                val arr = obj.optJSONArray(k) ?: continue
                if (arr.length() >= 2) {
                    out[tab] = arr.optInt(0, 0).coerceAtLeast(0) to arr.optInt(1, 0).coerceAtLeast(0)
                }
            }
            return out
        }

        private fun encodeGroupScrolls(map: Map<String, Pair<Int, Int>>): String {
            val obj = JSONObject()
            map.forEach { (key, pos) ->
                obj.put(key, JSONArray().put(pos.first).put(pos.second))
            }
            return obj.toString()
        }

        private fun decodeGroupScrolls(json: String): Map<String, Pair<Int, Int>> {
            val out = mutableMapOf<String, Pair<Int, Int>>()
            val obj = runCatching { JSONObject(json) }.getOrNull() ?: return out
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val arr = obj.optJSONArray(k) ?: continue
                if (arr.length() >= 2) {
                    out[k] = arr.optInt(0, 0).coerceAtLeast(0) to arr.optInt(1, 0).coerceAtLeast(0)
                }
            }
            return out
        }
    }
}
