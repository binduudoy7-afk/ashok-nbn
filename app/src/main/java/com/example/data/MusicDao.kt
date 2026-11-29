package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface MusicDao {
    @Query("SELECT * FROM songs ORDER BY title COLLATE NOCASE ASC")
    fun getAllSongs(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs WHERE isFavorite = 1 ORDER BY title COLLATE NOCASE ASC")
    fun getFavoriteSongs(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs")
    suspend fun getAllSongsSnapshot(): List<SongEntity>

    @Query("SELECT * FROM songs WHERE artworkManuallyOverridden = 0 AND hdChecked = 0")
    suspend fun getSongsPendingMetadata(): List<SongEntity>

    @Query("""
        SELECT p.id, p.name, p.createdAt, COUNT(ref.songId) AS songCount
        FROM playlists p
        LEFT JOIN playlist_song_cross_ref ref ON p.id = ref.playlistId
        GROUP BY p.id
        ORDER BY p.createdAt DESC
    """)
    fun getAllPlaylistsWithCount(): Flow<List<PlaylistWithCount>>

    @Query("SELECT s.* FROM songs s INNER JOIN playlist_song_cross_ref ref ON s.id = ref.songId WHERE ref.playlistId = :playlistId ORDER BY s.title COLLATE NOCASE ASC")
    fun getSongsForPlaylist(playlistId: Long): Flow<List<SongEntity>>

    @Query("""
        SELECT s.* FROM songs s
        INNER JOIN (
            SELECT songId, MAX(playedAt) AS latestPlayed
            FROM play_history
            GROUP BY songId
        ) h ON s.id = h.songId
        ORDER BY h.latestPlayed DESC
        LIMIT 50
    """)
    fun getRecentlyPlayedSongs(): Flow<List<SongEntity>>

    @Query("SELECT * FROM songs ORDER BY dateAdded DESC LIMIT 50")
    fun getRecentlyAddedSongs(): Flow<List<SongEntity>>

    @Query("SELECT DISTINCT folderName FROM songs ORDER BY folderName COLLATE NOCASE ASC")
    fun getAllFolders(): Flow<List<String>>

    @Query("SELECT * FROM songs WHERE folderName = :folderName ORDER BY title COLLATE NOCASE ASC")
    fun getSongsByFolder(folderName: String): Flow<List<SongEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSongs(songs: List<SongEntity>)

    @Query("DELETE FROM songs WHERE id NOT IN (:validIds)")
    suspend fun deleteMissingSongs(validIds: List<Long>)

    @Query("DELETE FROM songs")
    suspend fun deleteAllSongs()

    @Query("DELETE FROM songs WHERE id = :songId")
    suspend fun deleteSongById(songId: Long)

    @Query("DELETE FROM play_history WHERE songId = :songId")
    suspend fun deleteHistoryForSong(songId: Long)

    @Query("DELETE FROM playlist_song_cross_ref WHERE songId = :songId")
    suspend fun deleteCrossRefsForSong(songId: Long)

    @Query("""
        UPDATE songs SET
            artist = :artist,
            album = :album,
            localArtworkPath = :localArtworkPath,
            artworkStatus = :artworkStatus,
            metadataSource = :metadataSource,
            previousArtworkPath = :previousArtworkPath,
            previousMetadataSource = :previousMetadataSource,
            hdChecked = :hdChecked,
            artworkManuallyOverridden = :artworkManuallyOverridden
        WHERE id = :songId
    """)
    suspend fun updateSongArtworkAndMetadata(
        songId: Long,
        artist: String,
        album: String,
        localArtworkPath: String?,
        artworkStatus: Int,
        metadataSource: String?,
        previousArtworkPath: String?,
        previousMetadataSource: String?,
        hdChecked: Boolean,
        artworkManuallyOverridden: Boolean
    )

    @Transaction
    suspend fun syncScannedSongs(scanned: List<SongEntity>) {
        if (scanned.isEmpty()) {
            deleteAllSongs()
            return
        }
        val existingById = getAllSongsSnapshot().associateBy { it.id }
        val merged = scanned.map { song ->
            val old = existingById[song.id]
            if (old != null) {
                val keepArtist = if (song.artist == "Unknown Artist" && old.artist != "Unknown Artist") old.artist else song.artist
                val keepAlbum = if (song.album == "Unknown Album" && old.album != "Unknown Album") old.album else song.album
                song.copy(
                    artist = keepArtist,
                    album = keepAlbum,
                    isFavorite = old.isFavorite,
                    localArtworkPath = old.localArtworkPath,
                    artworkStatus = old.artworkStatus,
                    metadataSource = old.metadataSource,
                    previousArtworkPath = old.previousArtworkPath,
                    previousMetadataSource = old.previousMetadataSource,
                    hdChecked = old.hdChecked,
                    artworkManuallyOverridden = old.artworkManuallyOverridden
                )
            } else {
                song
            }
        }
        insertSongs(merged)
        deleteMissingSongs(merged.map { it.id })
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addSongToPlaylist(crossRef: PlaylistSongCrossRef)

    @Query("DELETE FROM playlist_song_cross_ref WHERE playlistId = :playlistId AND songId = :songId")
    suspend fun removeSongFromPlaylist(playlistId: Long, songId: Long)

    @Query("DELETE FROM playlist_song_cross_ref WHERE playlistId = :playlistId")
    suspend fun clearPlaylistCrossRefs(playlistId: Long)

    @Query("DELETE FROM playlists WHERE id = :playlistId")
    suspend fun deletePlaylist(playlistId: Long)

    @Query("UPDATE songs SET isFavorite = :isFavorite WHERE id = :songId")
    suspend fun updateFavorite(songId: Long, isFavorite: Boolean)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlayHistory(history: PlayHistoryEntity)

    @Query("SELECT * FROM songs WHERE title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' OR album LIKE '%' || :query || '%' ORDER BY title COLLATE NOCASE ASC")
    fun searchSongs(query: String): Flow<List<SongEntity>>
}
