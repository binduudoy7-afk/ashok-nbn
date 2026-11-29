package com.example

import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ArtworkStatus
import com.example.data.MusicDatabase
import com.example.data.SongEntity
import com.example.metadata.MetadataHttpClient
import com.example.metadata.MusicMetadataService
import com.example.repository.MusicRepository
import com.example.ui.components.SongRow
import com.example.ui.theme.IMusicTheme
import com.example.util.SongArtwork
import com.example.util.SongArtworkHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MetadataAndArtworkIntegrationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: MusicDatabase
    private lateinit var cacheDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, MusicDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        cacheDir = File(context.filesDir, "test_artwork_cache_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        db.close()
        cacheDir.deleteRecursively()
    }

    private fun createRealImageBytes(width: Int, height: Int): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun fakeJpegBytes(): ByteArray = createRealImageBytes(1000, 1000)

    @Test
    fun `itunes high res artwork and missing metadata enrichment persists to room and caches on disk`() = runTest {
        val itunesCalls = AtomicInteger(0)
        val imageCalls = AtomicInteger(0)
        val requestedUrls = mutableListOf<String>()

        val fakeClient = object : MetadataHttpClient {
            override fun getString(url: String, headers: Map<String, String>): String? {
                requestedUrls.add(url)
                if (url.contains("itunes.apple.com/search")) {
                    itunesCalls.incrementAndGet()
                    if (url.contains("Supermarket+Flowers")) {
                        return """
                            {
                              "resultCount": 1,
                              "results": [
                                {
                                  "trackName": "Supermarket Flowers",
                                  "artistName": "Ed Sheeran",
                                  "collectionName": "÷ (Divide)",
                                  "trackTimeMillis": 221000,
                                  "artworkUrl100": "https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/art/100x100bb.jpg"
                                }
                              ]
                            }
                        """.trimIndent()
                    }
                    if (url.contains("Shape+of+You")) {
                        return """
                            {
                              "resultCount": 1,
                              "results": [
                                {
                                  "trackName": "Shape of You",
                                  "artistName": "Ed Sheeran",
                                  "collectionName": "÷ (Divide)",
                                  "trackTimeMillis": 233000,
                                  "artworkUrl100": "https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/art/100x100bb.jpg"
                                }
                              ]
                            }
                        """.trimIndent()
                    }
                }
                return null
            }

            override fun getBytes(url: String, headers: Map<String, String>): ByteArray? {
                requestedUrls.add(url)
                if (url.contains("1400x1400bb.jpg") || url.contains("1000x1000bb.jpg")) {
                    imageCalls.incrementAndGet()
                    return fakeJpegBytes()
                }
                return null
            }
        }

        val service = MusicMetadataService(
            context = context,
            httpClient = fakeClient,
            cacheRootDir = cacheDir,
            musicBrainzMinIntervalMs = 0L
        )
        val repository = MusicRepository(context, db.musicDao(), service)

        // Song 1 has messy YouTube title + missing artist/album tags
        val song1 = SongEntity(
            id = 101L,
            title = "Ed Sheeran - Supermarket Flowers [Official Lyric Video]",
            artist = "Unknown Artist",
            album = "Unknown Album",
            duration = 221000L,
            uriString = "content://media/external/audio/media/101",
            albumArtUri = null,
            dateAdded = 1000L,
            folderName = "Download",
            filePath = "/storage/emulated/0/Download/Ed Sheeran - Supermarket Flowers.mp3"
        )
        // Song 2 shares the same album and artist
        val song2 = SongEntity(
            id = 102L,
            title = "Shape of You",
            artist = "Ed Sheeran",
            album = "÷ (Divide)",
            duration = 233000L,
            uriString = "content://media/external/audio/media/102",
            albumArtUri = null,
            dateAdded = 1001L,
            folderName = "Music"
        )

        db.musicDao().insertSongs(listOf(song1, song2))

        val resolved1 = repository.resolveAndPersistMetadata(song1)
        assertEquals("Ed Sheeran", resolved1.artist)
        assertEquals("÷ (Divide)", resolved1.album)
        assertEquals(ArtworkStatus.FOUND_ONLINE, resolved1.artworkStatus)
        assertEquals("iTunes", resolved1.metadataSource)
        assertNotNull(resolved1.localArtworkPath)
        assertTrue(File(resolved1.localArtworkPath!!).exists())
        assertTrue(requestedUrls.any { it.contains("1400x1400bb.jpg") })

        // Resolving song1 a second time hits local disk cache without network calls
        val beforeRepeatItunes = itunesCalls.get()
        val beforeRepeatImages = imageCalls.get()
        val resolved1Again = repository.resolveAndPersistMetadata(resolved1)
        assertEquals(resolved1.localArtworkPath, resolved1Again.localArtworkPath)
        assertEquals(beforeRepeatItunes, itunesCalls.get())
        assertEquals(beforeRepeatImages, imageCalls.get())

        // Song 2 on the same album reuses the album disk cache without downloading the image again
        val resolved2 = repository.resolveAndPersistMetadata(song2)
        assertEquals(resolved1.localArtworkPath, resolved2.localArtworkPath)
        assertEquals(1, imageCalls.get())

        // Verify Room persisted the enriched artist/album/artwork path
        val storedSongs = db.musicDao().getAllSongs().first()
        val stored1 = storedSongs.first { it.id == 101L }
        assertEquals("Ed Sheeran", stored1.artist)
        assertEquals("÷ (Divide)", stored1.album)
        assertEquals(ArtworkStatus.FOUND_ONLINE, stored1.artworkStatus)
    }

    @Test
    fun `musicbrainz and cover art archive fallback resolves artwork when itunes misses`() = runTest {
        val fakeClient = object : MetadataHttpClient {
            override fun getString(url: String, headers: Map<String, String>): String? {
                return when {
                    url.contains("itunes.apple.com") -> """{"resultCount":0,"results":[]}"""
                    url.contains("musicbrainz.org/ws/2/recording") -> """
                        {
                          "recordings": [
                            {
                              "title": "Midnight Signal",
                              "length": 195000,
                              "artist-credit": [{"name": "Indie Band", "joinphrase": ""}],
                              "releases": [
                                {
                                  "id": "rel-mbid-123",
                                  "title": "Neon Horizon",
                                  "release-group": {"id": "rg-mbid-456"}
                                }
                              ]
                            }
                          ]
                        }
                    """.trimIndent()
                    url.contains("coverartarchive.org/release/rel-mbid-123") -> """
                        {
                          "images": [
                            {
                              "front": true,
                              "image": "http://coverartarchive.org/release/rel-mbid-123/front.jpg",
                              "thumbnails": {
                                "1200": "https://coverartarchive.org/release/rel-mbid-123/front-1200.jpg",
                                "500": "https://coverartarchive.org/release/rel-mbid-123/front-500.jpg"
                              }
                            }
                          ]
                        }
                    """.trimIndent()
                    else -> null
                }
            }

            override fun getBytes(url: String, headers: Map<String, String>): ByteArray? {
                return if (url.contains("front-1200.jpg")) fakeJpegBytes() else null
            }
        }

        val service = MusicMetadataService(
            context = context,
            httpClient = fakeClient,
            cacheRootDir = cacheDir,
            musicBrainzMinIntervalMs = 0L
        )
        val repository = MusicRepository(context, db.musicDao(), service)

        val unknownSong = SongEntity(
            id = 202L,
            title = "Midnight Signal",
            artist = "Unknown Artist",
            album = "Unknown Album",
            duration = 195000L,
            uriString = "content://media/external/audio/media/202",
            albumArtUri = null,
            dateAdded = 2000L,
            folderName = "Music"
        )
        db.musicDao().insertSongs(listOf(unknownSong))

        val resolved = repository.resolveAndPersistMetadata(unknownSong)
        assertEquals("Indie Band", resolved.artist)
        assertEquals("Neon Horizon", resolved.album)
        assertEquals(ArtworkStatus.FOUND_ONLINE, resolved.artworkStatus)
        assertEquals("CoverArtArchive", resolved.metadataSource)
        assertNotNull(resolved.localArtworkPath)
        assertTrue(File(resolved.localArtworkPath!!).exists())
    }

    @Test
    fun `low confidence mismatch is rejected and error responses yield NOT_FOUND gracefully`() = runTest {
        val networkHits = AtomicInteger(0)
        val failingClient = object : MetadataHttpClient {
            override fun getString(url: String, headers: Map<String, String>): String? {
                networkHits.incrementAndGet()
                return if (url.contains("itunes.apple.com")) {
                    """
                        {
                          "resultCount": 1,
                          "results": [
                            {
                              "trackName": "Totally Different Unrelated Song",
                              "artistName": "Wrong Artist",
                              "collectionName": "Wrong Album",
                              "trackTimeMillis": 410000,
                              "artworkUrl100": "https://example.com/100x100bb.jpg"
                            }
                          ]
                        }
                    """.trimIndent()
                } else {
                    null
                }
            }

            override fun getBytes(url: String, headers: Map<String, String>): ByteArray? = null
        }

        val service = MusicMetadataService(
            context = context,
            httpClient = failingClient,
            cacheRootDir = cacheDir,
            musicBrainzMinIntervalMs = 0L
        )
        val song = SongEntity(
            id = 303L,
            title = "Rare Track Demo 01",
            artist = "Unknown Artist",
            album = "Unknown Album",
            duration = 120000L,
            uriString = "content://media/external/audio/media/303",
            albumArtUri = null,
            dateAdded = 3000L,
            folderName = "Download"
        )

        val result1 = service.resolveMetadataAndArtwork(song)
        assertEquals(ArtworkStatus.NOT_FOUND, result1.artworkStatus)
        assertNull(result1.localArtworkPath)
        assertEquals("Unknown Artist", result1.artist)

        val callsAfterFirst = networkHits.get()
        // Negative result is deduplicated so repeated lookups don't spam APIs
        val result2 = service.resolveMetadataAndArtwork(song)
        assertEquals(ArtworkStatus.NOT_FOUND, result2.artworkStatus)
        assertEquals(callsAfterFirst, networkHits.get())
    }

    @Test
    fun `song row and artwork composable display default placeholder when artwork is unavailable`() {
        val songWithoutArt = SongEntity(
            id = 404L,
            title = "Instrumental Memo",
            artist = "Unknown Artist",
            album = "Unknown Album",
            duration = 95000L,
            uriString = "content://media/external/audio/media/404",
            albumArtUri = null,
            dateAdded = 4000L,
            folderName = "Music",
            artworkStatus = ArtworkStatus.NOT_FOUND
        )
        val isCurrentState = mutableStateOf(false)

        composeRule.setContent {
            IMusicTheme {
                SongRow(
                    song = songWithoutArt,
                    isCurrent = isCurrentState.value,
                    onClick = {}
                )
            }
        }

        composeRule.onNodeWithTag("song_row_404").assertIsDisplayed()
        composeRule.onNodeWithTag("song_row_artwork_404", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("artwork_placeholder_icon", useUnmergedTree = true).assertIsDisplayed()
        assertNull(SongArtworkHelper.effectiveArtworkModel(songWithoutArt))
    }

    @Test
    fun `song artwork helper resolves cached local file over stale mediastore uri`() {
        val cachedFile = File(cacheDir, "sample_cover.jpg").apply {
            writeBytes(fakeJpegBytes())
        }
        val song = SongEntity(
            id = 505L,
            title = "Cached Track",
            artist = "Artist",
            album = "Album",
            duration = 180000L,
            uriString = "content://media/external/audio/media/505",
            albumArtUri = "content://media/external/audio/albumart/505",
            dateAdded = 5000L,
            folderName = "Music",
            localArtworkPath = cachedFile.absolutePath,
            artworkStatus = ArtworkStatus.FOUND_ONLINE,
            metadataSource = "iTunes"
        )

        val model = SongArtworkHelper.effectiveArtworkModel(song)
        assertEquals(cachedFile, model)

        composeRule.setContent {
            IMusicTheme {
                SongArtwork(
                    artworkModel = model,
                    fallbackSeed = "Cached Track|Artist",
                    contentDescription = "Cover",
                    modifier = Modifier.size(64.dp)
                )
            }
        }
    }

    @Test
    fun `automatically upgrades low-res local cover to higher-res online cover`() = runTest {
        val lowResLocalFile = File(cacheDir, "lowres_local.png").apply {
            writeBytes(createRealImageBytes(240, 240))
        }
        val hdRemoteBytes = createRealImageBytes(1400, 1400)

        val hdClient = object : MetadataHttpClient {
            override fun getString(url: String, headers: Map<String, String>): String? {
                return if (url.contains("itunes.apple.com")) {
                    """
                        {
                          "resultCount": 1,
                          "results": [
                            {
                              "trackName": "Happier",
                              "artistName": "Ed Sheeran",
                              "collectionName": "Divide",
                              "trackTimeMillis": 207000,
                              "artworkUrl100": "https://is1-ssl.mzstatic.com/image/thumb/art/100x100bb.jpg"
                            }
                          ]
                        }
                    """.trimIndent()
                } else null
            }

            override fun getBytes(url: String, headers: Map<String, String>): ByteArray? {
                return if (url.contains("1400x1400bb.jpg")) hdRemoteBytes else null
            }
        }

        val service = MusicMetadataService(
            context = context,
            httpClient = hdClient,
            cacheRootDir = cacheDir,
            musicBrainzMinIntervalMs = 0L
        )
        val repository = MusicRepository(context, db.musicDao(), service)

        val song = SongEntity(
            id = 606L,
            title = "Happier",
            artist = "Ed Sheeran",
            album = "Divide",
            duration = 207000L,
            uriString = "content://media/external/audio/media/606",
            albumArtUri = null,
            dateAdded = 6000L,
            folderName = "Download",
            localArtworkPath = lowResLocalFile.absolutePath,
            artworkStatus = ArtworkStatus.FOUND_LOCAL,
            metadataSource = "Local",
            hdChecked = false
        )
        db.musicDao().insertSongs(listOf(song))

        // Auto-upgrades from 240x240 to 1400x1400
        val upgraded = repository.resolveAndPersistMetadata(song)
        assertEquals(ArtworkStatus.FOUND_ONLINE, upgraded.artworkStatus)
        assertEquals("iTunes", upgraded.metadataSource)
        assertTrue(upgraded.hdChecked)
        assertEquals(1400 to 1400, SongArtworkHelper.readDimensions(upgraded.localArtworkPath))
    }

    @Test
    fun `does not replace local high-res artwork with lower-resolution online result`() = runTest {
        val highResLocalFile = File(cacheDir, "highres_local.png").apply {
            writeBytes(createRealImageBytes(1200, 1200))
        }
        val lowResOnlineBytes = createRealImageBytes(500, 500)

        val lowerResClient = object : MetadataHttpClient {
            override fun getString(url: String, headers: Map<String, String>): String? {
                return if (url.contains("itunes.apple.com")) {
                    """
                        {
                          "resultCount": 1,
                          "results": [
                            {
                              "trackName": "Crisp Track",
                              "artistName": "Artist",
                              "collectionName": "Album",
                              "trackTimeMillis": 200000,
                              "artworkUrl100": "https://is1-ssl.mzstatic.com/image/thumb/art/100x100bb.jpg"
                            }
                          ]
                        }
                    """.trimIndent()
                } else null
            }

            override fun getBytes(url: String, headers: Map<String, String>): ByteArray? {
                return if (url.contains("1400x1400bb.jpg")) lowResOnlineBytes else null
            }
        }

        val service = MusicMetadataService(
            context = context,
            httpClient = lowerResClient,
            cacheRootDir = cacheDir,
            musicBrainzMinIntervalMs = 0L
        )
        val song = SongEntity(
            id = 707L,
            title = "Crisp Track",
            artist = "Artist",
            album = "Album",
            duration = 200000L,
            uriString = "content://media/external/audio/media/707",
            albumArtUri = null,
            dateAdded = 7000L,
            folderName = "Music",
            localArtworkPath = highResLocalFile.absolutePath,
            artworkStatus = ArtworkStatus.FOUND_LOCAL,
            metadataSource = "Local",
            hdChecked = false
        )

        val result = service.resolveMetadataAndArtwork(song)
        assertEquals(highResLocalFile.absolutePath, result.localArtworkPath)
        assertEquals(ArtworkStatus.FOUND_LOCAL, result.artworkStatus)
        assertNull(result.previousArtworkPath)
        assertTrue(result.hdChecked)
    }
}
