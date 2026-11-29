package com.example.data

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.PrimaryKey

object ArtworkStatus {
    const val PENDING = 0
    const val FOUND_LOCAL = 1
    const val FOUND_ONLINE = 2
    const val NOT_FOUND = 3
}

@Immutable
@Entity(tableName = "songs")
data class SongEntity(
    @PrimaryKey val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Long,
    val uriString: String,
    val albumArtUri: String?,
    val dateAdded: Long,
    val folderName: String,
    val filePath: String = "",
    val sizeBytes: Long = 0L,
    val isFavorite: Boolean = false,
    val playCount: Int = 0,
    val localArtworkPath: String? = null,
    val artworkStatus: Int = ArtworkStatus.PENDING,
    val metadataSource: String? = null,
    val previousArtworkPath: String? = null,
    val previousMetadataSource: String? = null,
    val hdChecked: Boolean = false,
    val artworkManuallyOverridden: Boolean = false
)

@Immutable
@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Immutable
data class PlaylistWithCount(
    val id: Long,
    val name: String,
    val createdAt: Long,
    val songCount: Int
)

@Immutable
@Entity(tableName = "playlist_song_cross_ref", primaryKeys = ["playlistId", "songId"])
data class PlaylistSongCrossRef(
    val playlistId: Long,
    val songId: Long
)

@Immutable
@Entity(tableName = "play_history")
data class PlayHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val songId: Long,
    val playedAt: Long = System.currentTimeMillis()
)
