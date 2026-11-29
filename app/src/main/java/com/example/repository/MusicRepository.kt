package com.example.repository

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.example.data.ArtworkStatus
import com.example.data.MusicDao
import com.example.data.PlayHistoryEntity
import com.example.data.PlaylistEntity
import com.example.data.PlaylistSongCrossRef
import com.example.data.PlaylistWithCount
import com.example.data.SongEntity
import com.example.metadata.MusicMetadataService
import com.example.util.LrcLine
import com.example.util.LrcParser
import com.example.util.LrclibClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

class MusicRepository(
    private val context: Context,
    private val musicDao: MusicDao,
    private val metadataService: MusicMetadataService = MusicMetadataService(context)
) {
    private val prefs = context.getSharedPreferences("imusic_prefs", Context.MODE_PRIVATE)
    private val keyLinkedFolders = "lyrics_tree_uris"

    val allSongs: Flow<List<SongEntity>> = musicDao.getAllSongs()
    val favoriteSongs: Flow<List<SongEntity>> = musicDao.getFavoriteSongs()
    val playlists: Flow<List<PlaylistWithCount>> = musicDao.getAllPlaylistsWithCount()
    val recentlyPlayed: Flow<List<SongEntity>> = musicDao.getRecentlyPlayedSongs()
    val recentlyAdded: Flow<List<SongEntity>> = musicDao.getRecentlyAddedSongs()
    val allFolders: Flow<List<String>> = musicDao.getAllFolders()

    fun getSongsForPlaylist(playlistId: Long): Flow<List<SongEntity>> = musicDao.getSongsForPlaylist(playlistId)
    fun getSongsByFolder(folderName: String): Flow<List<SongEntity>> = musicDao.getSongsByFolder(folderName)
    fun search(query: String): Flow<List<SongEntity>> = musicDao.searchSongs(query)

    suspend fun scanLocalMusic(): Int {
        return withContext(Dispatchers.IO) {
            val songList = mutableListOf<SongEntity>()
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }

            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.DATA,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.SIZE
            )

            val selection = "(${MediaStore.Audio.Media.IS_MUSIC} != 0 OR " +
                "${MediaStore.Audio.Media.DATA} LIKE '%/Download/%' OR " +
                "${MediaStore.Audio.Media.DATA} LIKE '%/Music/%') " +
                "AND ${MediaStore.Audio.Media.IS_RINGTONE} = 0 " +
                "AND ${MediaStore.Audio.Media.IS_NOTIFICATION} = 0 " +
                "AND ${MediaStore.Audio.Media.IS_ALARM} = 0 " +
                "AND ${MediaStore.Audio.Media.DURATION} > 0"
            try {
                context.contentResolver.query(
                    collection,
                    projection,
                    selection,
                    null,
                    "${MediaStore.Audio.Media.TITLE} ASC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                    val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                    val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                    val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                    val dateAddedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)

                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val rawTitle = cursor.getString(titleCol) ?: ""
                        val rawArtist = cursor.getString(artistCol) ?: ""
                        val rawAlbum = cursor.getString(albumCol) ?: ""
                        val duration = cursor.getLong(durationCol)
                        val dataPath = cursor.getString(dataCol) ?: ""
                        val albumId = cursor.getLong(albumIdCol)
                        val dateAdded = cursor.getLong(dateAddedCol)
                        val sizeBytes = cursor.getLong(sizeCol)

                        val file = File(dataPath)
                        val folderName = file.parentFile?.name ?: "Music"
                        val title = if (rawTitle.isBlank() || rawTitle.equals("<unknown>", ignoreCase = true)) {
                            file.nameWithoutExtension.ifBlank { "Unknown Track" }
                        } else {
                            rawTitle
                        }
                        val artist = if (rawArtist.isBlank() || rawArtist.equals("<unknown>", ignoreCase = true)) {
                            "Unknown Artist"
                        } else {
                            rawArtist
                        }
                        val album = if (rawAlbum.isBlank() || rawAlbum.equals("<unknown>", ignoreCase = true)) {
                            "Unknown Album"
                        } else {
                            rawAlbum
                        }

                        val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                        val artworkUri = ContentUris.withAppendedId(
                            Uri.parse("content://media/external/audio/albumart"),
                            albumId
                        ).toString()

                        songList.add(
                            SongEntity(
                                id = id,
                                title = title,
                                artist = artist,
                                album = album,
                                duration = duration,
                                uriString = uri.toString(),
                                albumArtUri = artworkUri,
                                dateAdded = dateAdded,
                                folderName = folderName,
                                filePath = dataPath,
                                sizeBytes = sizeBytes
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            musicDao.syncScannedSongs(songList)
            songList.size
        }
    }

    fun getLinkedLyricsFolders(): Set<String> {
        return prefs.getStringSet(keyLinkedFolders, emptySet())?.toSet() ?: emptySet()
    }

    fun addLinkedLyricsFolder(treeUri: Uri) {
        val current = getLinkedLyricsFolders().toMutableSet()
        current.add(treeUri.toString())
        prefs.edit().putStringSet(keyLinkedFolders, current).apply()
    }

    suspend fun importLyricsFile(songId: Long, lrcUri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            val content = context.contentResolver.openInputStream(lrcUri)?.bufferedReader()?.use { it.readText() }
                ?: return@withContext false
            if (content.isBlank()) return@withContext false
            val dir = File(context.filesDir, "lyrics").apply { mkdirs() }
            File(dir, "$songId.lrc").writeText(content)
            true
        } catch (_: Exception) {
            false
        }
    }

    suspend fun loadLyricsForSong(song: SongEntity): List<LrcLine> = withContext(Dispatchers.IO) {
        LrcParser.loadLyricsForSong(context, song, getLinkedLyricsFolders())
    }

    suspend fun fetchAndCacheOnlineLyrics(song: SongEntity): List<LrcLine> = withContext(Dispatchers.IO) {
        val track = LrclibClient.fetchLyricsWithFallback(
            rawTitle = song.title,
            rawArtist = song.artist,
            rawAlbum = song.album,
            durationMs = song.duration,
            filePath = song.filePath
        ) ?: return@withContext emptyList()

        val lyricsText = track.bestLyricsText ?: return@withContext emptyList()
        val parsed = LrcParser.parse(lyricsText)
        if (parsed.isEmpty()) return@withContext emptyList()

        // Save for permanent offline usage
        try {
            val dir = File(context.filesDir, "lyrics").apply { mkdirs() }
            File(dir, "${song.id}.lrc").writeText(lyricsText)
        } catch (_: Exception) {
        }
        parsed
    }

    suspend fun toggleFavorite(songId: Long, isFavorite: Boolean) {
        musicDao.updateFavorite(songId, isFavorite)
    }

    suspend fun createPlaylist(name: String): Long {
        return musicDao.insertPlaylist(PlaylistEntity(name = name))
    }

    suspend fun addSongToPlaylist(playlistId: Long, songId: Long) {
        musicDao.addSongToPlaylist(PlaylistSongCrossRef(playlistId, songId))
    }

    suspend fun removeSongFromPlaylist(playlistId: Long, songId: Long) {
        musicDao.removeSongFromPlaylist(playlistId, songId)
    }

    suspend fun deletePlaylist(playlistId: Long) {
        musicDao.clearPlaylistCrossRefs(playlistId)
        musicDao.deletePlaylist(playlistId)
    }

    suspend fun recordPlay(songId: Long) {
        musicDao.insertPlayHistory(PlayHistoryEntity(songId = songId))
    }

    suspend fun getSongsPendingMetadata(): List<SongEntity> = withContext(Dispatchers.IO) {
        musicDao.getSongsPendingMetadata()
    }

    suspend fun resolveAndPersistMetadata(
        song: SongEntity,
        forceRefresh: Boolean = false
    ): SongEntity = withContext(Dispatchers.IO) {
        val result = metadataService.resolveMetadataAndArtwork(song, forceRefresh = forceRefresh)
        musicDao.updateSongArtworkAndMetadata(
            songId = song.id,
            artist = result.artist,
            album = result.album,
            localArtworkPath = result.localArtworkPath,
            artworkStatus = result.artworkStatus,
            metadataSource = result.metadataSource,
            previousArtworkPath = result.previousArtworkPath,
            previousMetadataSource = result.previousMetadataSource,
            hdChecked = result.hdChecked,
            artworkManuallyOverridden = if (forceRefresh) false else song.artworkManuallyOverridden
        )
        song.copy(
            artist = result.artist,
            album = result.album,
            localArtworkPath = result.localArtworkPath,
            artworkStatus = result.artworkStatus,
            metadataSource = result.metadataSource,
            previousArtworkPath = result.previousArtworkPath,
            previousMetadataSource = result.previousMetadataSource,
            hdChecked = result.hdChecked,
            artworkManuallyOverridden = if (forceRefresh) false else song.artworkManuallyOverridden
        )
    }

    suspend fun deleteSongFromDb(songId: Long) {
        musicDao.deleteHistoryForSong(songId)
        musicDao.deleteCrossRefsForSong(songId)
        musicDao.deleteSongById(songId)
    }
}
