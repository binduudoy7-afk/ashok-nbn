package com.example.viewmodel

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.data.AppStateStore
import com.example.data.ArtworkStatus
import com.example.data.MusicDatabase
import com.example.data.PersistedPlaybackState
import com.example.data.PersistedUiState
import com.example.data.PlaylistWithCount
import com.example.data.SongEntity
import com.example.repository.MusicRepository
import com.example.service.MusicService
import com.example.ui.screens.GroupDestination
import com.example.ui.theme.MiniPlayerBackground
import com.example.util.ArtworkColorUtil
import com.example.util.LrcLine
import com.example.util.SongArtworkHelper
import com.example.util.SongThemeColors
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

@Immutable
data class SongsLibraryState(
    val sortedSongs: List<SongEntity> = emptyList(),
    val groupedSongs: Map<String, List<SongEntity>> = emptyMap(),
    val letters: List<String> = emptyList(),
    val letterIndexMap: Map<String, Int> = emptyMap()
)

@Immutable
data class GroupSummaryItem(
    val name: String,
    val songCount: Int,
    val artworkModel: Any? = null
)

enum class RepeatMode { ALL, ONE, SHUFFLE }

enum class DeepFieldPreset(val label: String) {
    OFF("Off"),
    SURROUND("DeepField Surround"),
    BASS("DeepField Bass"),
    VOCAL("DeepField Vocal")
}

class MusicViewModel(application: Application) : AndroidViewModel(application) {
    private val repository: MusicRepository
    private val stateStore = AppStateStore(application)
    private var persistedUiStateVar: PersistedUiState = stateStore.loadUiState()
    val persistedUiState: PersistedUiState
        get() = persistedUiStateVar
    private var savedPlaybackState: PersistedPlaybackState = stateStore.loadPlaybackState()
    private var playbackRestoredFromDisk = false
    private var pendingControllerQueueIds: List<Long> = emptyList()
    private val audioManager: AudioManager =
        application.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    init {
        val dao = MusicDatabase.getDatabase(application).musicDao()
        repository = MusicRepository(application, dao)
    }

    val allSongs: StateFlow<List<SongEntity>> = repository.allSongs.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val songsLibraryState: StateFlow<SongsLibraryState> = allSongs
        .map { songs ->
            val sorted = songs.sortedBy { it.title.lowercase() }
            val grouped = sorted.groupBy { sectionKeyForTitle(it.title) }
                .toSortedMap(compareBy<String> { if (it == "#") 1 else 0 }.thenBy { it })
            val indexMap = HashMap<String, Int>(grouped.size)
            var idx = 0
            grouped.forEach { (letter, group) ->
                indexMap[letter] = idx
                idx += 1 + group.size
            }
            SongsLibraryState(
                sortedSongs = sorted,
                groupedSongs = grouped,
                letters = grouped.keys.toList(),
                letterIndexMap = indexMap
            )
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SongsLibraryState())

    val artistsSummary: StateFlow<List<GroupSummaryItem>> = allSongs
        .map { songs ->
            songs.groupBy { it.artist }
                .entries
                .sortedBy { it.key.lowercase() }
                .map {
                    GroupSummaryItem(
                        name = it.key,
                        songCount = it.value.size,
                        artworkModel = SongArtworkHelper.bestGroupArtworkModel(it.value)
                    )
                }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val albumsSummary: StateFlow<List<GroupSummaryItem>> = allSongs
        .map { songs ->
            songs.groupBy { it.album }
                .entries
                .sortedBy { it.key.lowercase() }
                .map {
                    GroupSummaryItem(
                        name = it.key,
                        songCount = it.value.size,
                        artworkModel = SongArtworkHelper.bestGroupArtworkModel(it.value)
                    )
                }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favoriteSongs: StateFlow<List<SongEntity>> = repository.favoriteSongs.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val playlists: StateFlow<List<PlaylistWithCount>> = repository.playlists.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val recentlyPlayed: StateFlow<List<SongEntity>> = repository.recentlyPlayed.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val recentlyAdded: StateFlow<List<SongEntity>> = repository.recentlyAdded.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )
    val allFolders: StateFlow<List<String>> = repository.allFolders.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()
    )

    private val _currentSongId = MutableStateFlow<Long?>(null)
    private val _queue = MutableStateFlow<List<SongEntity>>(emptyList())
    val queue: StateFlow<List<SongEntity>> = _queue.asStateFlow()

    val currentSong: StateFlow<SongEntity?> = combine(_currentSongId, allSongs, _queue) { id, all, q ->
        if (id == null) null else all.find { it.id == id } ?: q.find { it.id == id }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentPosition = MutableStateFlow(0L)
    val currentPosition: StateFlow<Long> = _currentPosition.asStateFlow()

    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()

    private val _repeatMode = MutableStateFlow(RepeatMode.ALL)
    val repeatMode: StateFlow<RepeatMode> = _repeatMode.asStateFlow()

    private val _songTheme = MutableStateFlow(ArtworkColorUtil.defaultTheme())
    val songTheme: StateFlow<SongThemeColors> = _songTheme.asStateFlow()

    private val _miniPlayerTint = MutableStateFlow(MiniPlayerBackground)
    val miniPlayerTint: StateFlow<Color> = _miniPlayerTint.asStateFlow()

    private val _lyrics = MutableStateFlow<List<LrcLine>>(emptyList())
    val lyrics: StateFlow<List<LrcLine>> = _lyrics.asStateFlow()

    private val _mediaVolume = MutableStateFlow(readSystemVolume())
    val mediaVolume: StateFlow<Float> = _mediaVolume.asStateFlow()

    private val _deepFieldPreset = MutableStateFlow(DeepFieldPreset.SURROUND)
    val deepFieldPreset: StateFlow<DeepFieldPreset> = _deepFieldPreset.asStateFlow()

    private val _sleepTimerRemainingSec = MutableStateFlow<Int?>(null)
    val sleepTimerRemainingSec: StateFlow<Int?> = _sleepTimerRemainingSec.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _linkedLyricsFolderCount = MutableStateFlow(repository.getLinkedLyricsFolders().size)
    val linkedLyricsFolderCount: StateFlow<Int> = _linkedLyricsFolderCount.asStateFlow()

    private val _isLoadingLyrics = MutableStateFlow(false)
    val isLoadingLyrics: StateFlow<Boolean> = _isLoadingLyrics.asStateFlow()

    private val _loadingArtworkIds = MutableStateFlow<Set<Long>>(emptySet())
    val loadingArtworkIds: StateFlow<Set<Long>> = _loadingArtworkIds.asStateFlow()

    private val onlineCheckedSongIds = mutableSetOf<Long>()
    private var lyricsFetchJob: Job? = null
    private var playQueueJob: Job? = null
    private var enrichmentJob: Job? = null
    private val enrichmentSemaphore = Semaphore(2)

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var sleepTimerJob: Job? = null

    init {
        runCatching { RepeatMode.valueOf(savedPlaybackState.repeatMode) }.getOrNull()?.let {
            _repeatMode.value = it
        }
        runCatching { DeepFieldPreset.valueOf(savedPlaybackState.deepFieldPreset) }.getOrNull()?.let {
            _deepFieldPreset.value = it
        }
        if (persistedUiStateVar.searchQuery.isNotEmpty()) {
            _searchQuery.value = persistedUiStateVar.searchQuery
        }

        val sessionToken = SessionToken(application, ComponentName(application, MusicService::class.java))
        val future = MediaController.Builder(application, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener({
            try {
                mediaController = future.get().apply {
                    _isPlaying.value = isPlaying
                    _duration.value = duration.coerceAtLeast(0L)
                    _currentPosition.value = currentPosition.coerceAtLeast(0L)
                    if (mediaItemCount > 0) {
                        playbackRestoredFromDisk = true
                        syncQueueFromControllerIfNeeded(this)
                        currentMediaItem?.let { updateCurrentSongFromMediaItem(it, recordHistory = false) }
                        applyRepeatModeToController(this, _repeatMode.value)
                    } else if (_currentSongId.value != null && _queue.value.isNotEmpty()) {
                        prepareRestoredQueueOnController(
                            controller = this,
                            queueToPrepare = _queue.value,
                            songId = _currentSongId.value!!,
                            positionMs = _currentPosition.value
                        )
                    }
                    addListener(object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            _isPlaying.value = isPlaying
                            if (!isPlaying) {
                                persistPlaybackStateNow(commitSync = false)
                            }
                        }

                        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                            updateCurrentSongFromMediaItem(mediaItem, recordHistory = true)
                            persistPlaybackStateNow(commitSync = false)
                        }

                        override fun onPlaybackStateChanged(playbackState: Int) {
                            _duration.value = duration.coerceAtLeast(0L)
                        }
                    })
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }, MoreExecutors.directExecutor())

        // Restore queued track & position once Room emits the song library
        viewModelScope.launch {
            allSongs.collect { songs ->
                if (songs.isNotEmpty()) {
                    if (pendingControllerQueueIds.isNotEmpty() && _queue.value.isEmpty()) {
                        val byId = songs.associateBy { it.id }
                        val synced = pendingControllerQueueIds.mapNotNull { byId[it] }
                        if (synced.isNotEmpty()) {
                            _queue.value = synced
                        }
                        pendingControllerQueueIds = emptyList()
                    }
                    if (!playbackRestoredFromDisk) {
                        playbackRestoredFromDisk = true
                        if (_currentSongId.value == null) {
                            restorePlaybackFromSaved(songs)
                        }
                    }
                }
            }
        }

        // Poll playback position only actively while playing
        viewModelScope.launch {
            var tickCount = 0
            while (isActive) {
                val controller = mediaController
                if (controller != null && _isPlaying.value) {
                    val pos = controller.currentPosition.coerceAtLeast(0L)
                    val dur = controller.duration.coerceAtLeast(0L)
                    if (_currentPosition.value != pos) {
                        _currentPosition.value = pos
                    }
                    if (dur > 0L && _duration.value != dur) {
                        _duration.value = dur
                    }
                    tickCount++
                    if (tickCount >= 16) {
                        tickCount = 0
                        stateStore.savePlaybackPositionOnly(pos, commitSync = false)
                    }
                    delay(120L)
                } else {
                    tickCount = 0
                    delay(400L)
                }
            }
        }

        // Extract dynamic background theme whenever active song ID or resolved artwork changes
        viewModelScope.launch {
            currentSong
                .distinctUntilChangedBy { "${it?.id}|${it?.localArtworkPath.orEmpty()}" }
                .collect { song ->
                    if (song == null) {
                        val def = ArtworkColorUtil.defaultTheme()
                        _songTheme.value = def
                        _miniPlayerTint.value = def.miniPlayerColor
                    } else {
                        if (_duration.value == 0L && song.duration > 0L) {
                            _duration.value = song.duration
                        }
                        val theme = ArtworkColorUtil.extractSongTheme(getApplication(), song)
                        _songTheme.value = theme
                        _miniPlayerTint.value = theme.miniPlayerColor
                        if (!song.hdChecked && !song.artworkManuallyOverridden) {
                            viewModelScope.launch {
                                resolveMetadataForSong(song)
                            }
                        }
                    }
                }
        }

        // Load lyrics only when active song ID changes (not when artwork finishes downloading)
        viewModelScope.launch {
            currentSong
                .distinctUntilChangedBy { it?.id }
                .collect { song ->
                    lyricsFetchJob?.cancel()
                    _isLoadingLyrics.value = false
                    if (song == null) {
                        _lyrics.value = emptyList()
                    } else {
                        loadOrFetchLyricsForSong(song, forceOnline = false)
                    }
                }
        }

        // Resume background artwork/metadata enrichment for any pending songs already in Room
        enrichPendingSongsMetadata()
    }

    private fun loadOrFetchLyricsForSong(song: SongEntity, forceOnline: Boolean, onDone: ((Boolean) -> Unit)? = null) {
        lyricsFetchJob?.cancel()
        lyricsFetchJob = viewModelScope.launch {
            val local = if (forceOnline) emptyList() else repository.loadLyricsForSong(song)
            if (local.isNotEmpty()) {
                if (currentSong.value?.id == song.id) {
                    _lyrics.value = local
                    _isLoadingLyrics.value = false
                }
                onDone?.invoke(true)
                return@launch
            }

            if (currentSong.value?.id == song.id) {
                _lyrics.value = emptyList()
            }

            if (!forceOnline && onlineCheckedSongIds.contains(song.id)) {
                onDone?.invoke(false)
                return@launch
            }

            onlineCheckedSongIds.add(song.id)
            if (currentSong.value?.id == song.id) {
                _isLoadingLyrics.value = true
            }

            val online = repository.fetchAndCacheOnlineLyrics(song)
            if (currentSong.value?.id == song.id) {
                if (online.isNotEmpty()) {
                    _lyrics.value = online
                }
                _isLoadingLyrics.value = false
            }
            onDone?.invoke(online.isNotEmpty())
        }
    }

    fun searchOnlineLyricsForCurrentSong(onComplete: (Boolean) -> Unit = {}) {
        val song = currentSong.value
        if (song == null) {
            onComplete(false)
            return
        }
        loadOrFetchLyricsForSong(song, forceOnline = true, onDone = onComplete)
    }

    fun scanMusic(onComplete: (Int) -> Unit = {}) {
        viewModelScope.launch {
            _isScanning.value = true
            val count = repository.scanLocalMusic()
            _isScanning.value = false
            onComplete(count)
            enrichPendingSongsMetadata()
        }
    }

    private suspend fun resolveMetadataForSong(song: SongEntity, forceRefresh: Boolean = false): SongEntity {
        if (!forceRefresh && _loadingArtworkIds.value.contains(song.id)) return song
        _loadingArtworkIds.update { it + song.id }
        return try {
            enrichmentSemaphore.withPermit {
                repository.resolveAndPersistMetadata(song, forceRefresh = forceRefresh)
            }
        } finally {
            _loadingArtworkIds.update { it - song.id }
        }
    }

    fun findHigherResArtworkForCurrentSong(onComplete: (Boolean) -> Unit = {}) {
        val song = currentSong.value
        if (song == null) {
            onComplete(false)
            return
        }
        viewModelScope.launch {
            val updated = resolveMetadataForSong(song, forceRefresh = true)
            val upgraded = !updated.localArtworkPath.isNullOrBlank() &&
                updated.localArtworkPath != song.localArtworkPath
            onComplete(upgraded)
        }
    }

    fun enrichPendingSongsMetadata() {
        enrichmentJob?.cancel()
        enrichmentJob = viewModelScope.launch(Dispatchers.IO) {
            val pending = repository.getSongsPendingMetadata()
            if (pending.isEmpty()) return@launch
            pending.map { song ->
                async {
                    resolveMetadataForSong(song)
                }
            }.awaitAll()
        }
    }

    fun linkLyricsFolder(treeUri: Uri) {
        try {
            getApplication<Application>().contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
        }
        repository.addLinkedLyricsFolder(treeUri)
        _linkedLyricsFolderCount.value = repository.getLinkedLyricsFolders().size
        refreshCurrentLyrics()
    }

    fun importLyricsForCurrentSong(lrcUri: Uri, onComplete: (Boolean) -> Unit = {}) {
        val song = currentSong.value
        if (song == null) {
            onComplete(false)
            return
        }
        viewModelScope.launch {
            val ok = repository.importLyricsFile(song.id, lrcUri)
            if (ok) {
                _lyrics.value = repository.loadLyricsForSong(song)
            }
            onComplete(ok)
        }
    }

    fun refreshCurrentLyrics() {
        val song = currentSong.value ?: return
        viewModelScope.launch {
            _lyrics.value = repository.loadLyricsForSong(song)
        }
    }

    fun getSongsForPlaylist(playlistId: Long): Flow<List<SongEntity>> =
        repository.getSongsForPlaylist(playlistId)

    fun getSongsByFolder(folderName: String): Flow<List<SongEntity>> =
        repository.getSongsByFolder(folderName)

    fun playSong(song: SongEntity, newQueue: List<SongEntity> = allSongs.value) {
        val queueToUse = if (newQueue.isNotEmpty()) newQueue else listOf(song)
        val previousQueue = _queue.value
        val sameQueue = previousQueue.size == queueToUse.size &&
            previousQueue.firstOrNull()?.id == queueToUse.firstOrNull()?.id &&
            previousQueue.lastOrNull()?.id == queueToUse.lastOrNull()?.id

        playbackRestoredFromDisk = true
        _queue.value = queueToUse
        _currentSongId.value = song.id
        _duration.value = song.duration
        _currentPosition.value = 0L

        persistPlaybackStateNow(
            songId = song.id,
            queue = queueToUse,
            positionMs = 0L,
            commitSync = false
        )

        viewModelScope.launch {
            repository.recordPlay(song.id)
        }

        val controller = mediaController ?: return
        playQueueJob?.cancel()
        playQueueJob = viewModelScope.launch {
            val index = withContext(Dispatchers.Default) {
                queueToUse.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
            }
            if (sameQueue && controller.mediaItemCount == queueToUse.size) {
                controller.seekToDefaultPosition(index)
                controller.play()
                return@launch
            }

            val mediaItems = withContext(Dispatchers.Default) {
                buildMediaItems(queueToUse)
            }
            controller.setMediaItems(mediaItems, index, 0L)
            applyRepeatModeToController(controller, _repeatMode.value)
            controller.prepare()
            controller.play()
        }
    }

    private fun buildMediaItems(songs: List<SongEntity>): List<MediaItem> =
        songs.map { s ->
            val resolvedArtUri = s.localArtworkPath
                ?.takeIf { it.isNotBlank() && File(it).exists() }
                ?.let { Uri.fromFile(File(it)) }
                ?: s.albumArtUri?.let { Uri.parse(it) }
            MediaItem.Builder()
                .setUri(Uri.parse(s.uriString))
                .setMediaId(s.id.toString())
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(s.title)
                        .setArtist(s.artist)
                        .setAlbumTitle(s.album)
                        .setArtworkUri(resolvedArtUri)
                        .build()
                )
                .build()
        }

    private fun restorePlaybackFromSaved(songs: List<SongEntity>) {
        val targetId = savedPlaybackState.songId ?: return
        val songsById = songs.associateBy { it.id }
        val targetSong = songsById[targetId] ?: return
        val restoredQueue = savedPlaybackState.queueIds
            .mapNotNull { songsById[it] }
            .ifEmpty { listOf(targetSong) }
        val finalQueue = if (restoredQueue.any { it.id == targetSong.id }) {
            restoredQueue
        } else {
            listOf(targetSong) + restoredQueue
        }

        _queue.value = finalQueue
        _currentSongId.value = targetSong.id
        val dur = targetSong.duration.coerceAtLeast(0L)
        _duration.value = dur
        val safePos = if (dur > 0L) {
            savedPlaybackState.positionMs.coerceIn(0L, dur)
        } else {
            savedPlaybackState.positionMs.coerceAtLeast(0L)
        }
        _currentPosition.value = safePos

        val controller = mediaController
        if (controller != null && controller.mediaItemCount == 0) {
            prepareRestoredQueueOnController(
                controller = controller,
                queueToPrepare = finalQueue,
                songId = targetSong.id,
                positionMs = safePos
            )
        }
    }

    private fun prepareRestoredQueueOnController(
        controller: MediaController,
        queueToPrepare: List<SongEntity>,
        songId: Long,
        positionMs: Long
    ) {
        playQueueJob?.cancel()
        playQueueJob = viewModelScope.launch {
            val index = withContext(Dispatchers.Default) {
                queueToPrepare.indexOfFirst { it.id == songId }.coerceAtLeast(0)
            }
            val mediaItems = withContext(Dispatchers.Default) {
                buildMediaItems(queueToPrepare)
            }
            controller.setMediaItems(mediaItems, index, positionMs.coerceAtLeast(0L))
            applyRepeatModeToController(controller, _repeatMode.value)
            controller.prepare()
        }
    }

    private fun syncQueueFromControllerIfNeeded(controller: MediaController) {
        if (_queue.value.isNotEmpty() || controller.mediaItemCount <= 0) return
        val ids = (0 until controller.mediaItemCount).mapNotNull { idx ->
            controller.getMediaItemAt(idx).mediaId.toLongOrNull()
        }
        if (ids.isEmpty()) return
        val currentSongs = allSongs.value
        if (currentSongs.isNotEmpty()) {
            val byId = currentSongs.associateBy { it.id }
            val synced = ids.mapNotNull { byId[it] }
            if (synced.isNotEmpty()) {
                _queue.value = synced
            }
        } else {
            pendingControllerQueueIds = ids
        }
    }

    private fun sectionKeyForTitle(title: String): String {
        val first = title.trimStart().firstOrNull()?.uppercaseChar() ?: return "#"
        return if (first in 'A'..'Z') first.toString() else "#"
    }

    fun togglePlayPause() {
        mediaController?.let { controller ->
            if (controller.isPlaying) {
                controller.pause()
            } else {
                if (controller.mediaItemCount == 0 && allSongs.value.isNotEmpty()) {
                    playSong(allSongs.value.first(), allSongs.value)
                } else {
                    controller.play()
                }
            }
        }
    }

    fun skipNext() {
        val controller = mediaController ?: return
        val targetIndex = controller.nextMediaItemIndex
        if (targetIndex != C.INDEX_UNSET && targetIndex in 0 until controller.mediaItemCount) {
            updateOptimisticallyForControllerIndex(controller, targetIndex)
            controller.seekToNextMediaItem()
            controller.play()
            persistPlaybackStateNow(positionMs = 0L, commitSync = false)
        } else if (controller.mediaItemCount > 0) {
            updateOptimisticallyForControllerIndex(controller, 0)
            controller.seekTo(0, 0L)
            controller.play()
            persistPlaybackStateNow(positionMs = 0L, commitSync = false)
        }
    }

    fun skipPrevious() {
        val controller = mediaController ?: return
        if (controller.currentPosition > 3000L) {
            _currentPosition.value = 0L
            controller.seekTo(0L)
            stateStore.savePlaybackPositionOnly(0L, commitSync = false)
        } else {
            val targetIndex = controller.previousMediaItemIndex
            if (targetIndex != C.INDEX_UNSET && targetIndex in 0 until controller.mediaItemCount) {
                updateOptimisticallyForControllerIndex(controller, targetIndex)
                controller.seekToPreviousMediaItem()
                controller.play()
                persistPlaybackStateNow(positionMs = 0L, commitSync = false)
            } else {
                _currentPosition.value = 0L
                controller.seekTo(0L)
                stateStore.savePlaybackPositionOnly(0L, commitSync = false)
            }
        }
    }

    private fun updateOptimisticallyForControllerIndex(controller: MediaController, index: Int) {
        val item = controller.getMediaItemAt(index)
        val targetId = item.mediaId.toLongOrNull() ?: return
        val targetSong = _queue.value.find { it.id == targetId } ?: allSongs.value.find { it.id == targetId }
        _currentSongId.value = targetId
        _currentPosition.value = 0L
        if (targetSong != null && targetSong.duration > 0L) {
            _duration.value = targetSong.duration
        }
    }

    fun seekTo(positionMs: Long) {
        _currentPosition.value = positionMs
        mediaController?.seekTo(positionMs)
        stateStore.savePlaybackPositionOnly(positionMs, commitSync = false)
    }

    fun toggleRepeatMode() {
        val next = when (_repeatMode.value) {
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.SHUFFLE
            RepeatMode.SHUFFLE -> RepeatMode.ALL
        }
        _repeatMode.value = next
        mediaController?.let { applyRepeatModeToController(it, next) }
        persistPlaybackStateNow(commitSync = false)
    }

    private fun applyRepeatModeToController(controller: MediaController, mode: RepeatMode) {
        when (mode) {
            RepeatMode.ALL -> {
                controller.repeatMode = Player.REPEAT_MODE_ALL
                controller.shuffleModeEnabled = false
            }
            RepeatMode.ONE -> {
                controller.repeatMode = Player.REPEAT_MODE_ONE
                controller.shuffleModeEnabled = false
            }
            RepeatMode.SHUFFLE -> {
                controller.repeatMode = Player.REPEAT_MODE_ALL
                controller.shuffleModeEnabled = true
            }
        }
    }

    fun toggleFavorite(song: SongEntity) {
        viewModelScope.launch {
            repository.toggleFavorite(song.id, !song.isFavorite)
        }
    }

    fun createPlaylist(name: String, onCreated: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val id = repository.createPlaylist(name.trim())
            onCreated(id)
        }
    }

    fun addSongToPlaylist(playlistId: Long, songId: Long) {
        viewModelScope.launch {
            repository.addSongToPlaylist(playlistId, songId)
        }
    }

    fun removeSongFromPlaylist(playlistId: Long, songId: Long) {
        viewModelScope.launch {
            repository.removeSongFromPlaylist(playlistId, songId)
        }
    }

    fun deletePlaylist(playlistId: Long) {
        viewModelScope.launch {
            repository.deletePlaylist(playlistId)
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        if (persistedUiStateVar.searchQuery != query) {
            persistedUiStateVar = persistedUiStateVar.copy(searchQuery = query)
            stateStore.saveUiState(persistedUiStateVar, commitSync = false)
        }
    }

    fun setDeepFieldPreset(preset: DeepFieldPreset) {
        _deepFieldPreset.value = preset
        persistPlaybackStateNow(commitSync = false)
    }

    fun updateLibraryTab(tab: Int) {
        val clamped = tab.coerceIn(0, 3)
        if (persistedUiStateVar.selectedLibraryTab != clamped) {
            persistedUiStateVar = persistedUiStateVar.copy(selectedLibraryTab = clamped)
            stateStore.saveUiState(persistedUiStateVar, commitSync = false)
        }
    }

    fun updateNavigationState(
        groupStack: List<GroupDestination>,
        showSearch: Boolean,
        showNowPlaying: Boolean
    ) {
        if (persistedUiStateVar.groupStack != groupStack ||
            persistedUiStateVar.showSearch != showSearch ||
            persistedUiStateVar.showNowPlaying != showNowPlaying
        ) {
            persistedUiStateVar = persistedUiStateVar.copy(
                groupStack = groupStack,
                showSearch = showSearch,
                showNowPlaying = showNowPlaying
            )
            stateStore.saveUiState(persistedUiStateVar, commitSync = false)
        }
    }

    fun updateNowPlayingPage(page: Int) {
        val clamped = page.coerceIn(0, 1)
        if (persistedUiStateVar.nowPlayingPage != clamped) {
            persistedUiStateVar = persistedUiStateVar.copy(nowPlayingPage = clamped)
            stateStore.saveUiState(persistedUiStateVar, commitSync = false)
        }
    }

    fun getSavedTabScroll(tab: Int): Pair<Int, Int> =
        persistedUiStateVar.tabScrollPositions[tab] ?: (0 to 0)

    fun updateTabScroll(tab: Int, index: Int, offset: Int) {
        val pair = index.coerceAtLeast(0) to offset.coerceAtLeast(0)
        if (persistedUiStateVar.tabScrollPositions[tab] != pair) {
            val updated = persistedUiStateVar.tabScrollPositions.toMutableMap()
            updated[tab] = pair
            persistedUiStateVar = persistedUiStateVar.copy(tabScrollPositions = updated)
            stateStore.saveUiState(persistedUiStateVar, commitSync = false)
        }
    }

    fun getSavedGroupScroll(key: String): Pair<Int, Int> =
        persistedUiStateVar.groupScrollPositions[key] ?: (0 to 0)

    fun updateGroupScroll(key: String, index: Int, offset: Int) {
        val pair = index.coerceAtLeast(0) to offset.coerceAtLeast(0)
        if (persistedUiStateVar.groupScrollPositions[key] != pair) {
            val updated = persistedUiStateVar.groupScrollPositions.toMutableMap()
            updated[key] = pair
            persistedUiStateVar = persistedUiStateVar.copy(groupScrollPositions = updated)
            stateStore.saveUiState(persistedUiStateVar, commitSync = false)
        }
    }

    fun flushPersistedState(commitSync: Boolean = true) {
        val livePos = mediaController?.let { ctrl ->
            if (ctrl.mediaItemCount > 0) ctrl.currentPosition.coerceAtLeast(0L) else _currentPosition.value
        } ?: _currentPosition.value
        if (_currentSongId.value != null || playbackRestoredFromDisk) {
            persistPlaybackStateNow(positionMs = livePos, commitSync = commitSync)
        }
        stateStore.saveUiState(persistedUiStateVar, commitSync = commitSync)
    }

    private fun persistPlaybackStateNow(
        songId: Long? = _currentSongId.value,
        queue: List<SongEntity> = _queue.value,
        positionMs: Long = mediaController?.currentPosition?.coerceAtLeast(0L) ?: _currentPosition.value,
        commitSync: Boolean = false
    ) {
        if (songId == null && !playbackRestoredFromDisk) return
        stateStore.savePlaybackState(
            songId = songId,
            queueIds = queue.map { it.id },
            positionMs = positionMs,
            repeatMode = _repeatMode.value.name,
            deepFieldPreset = _deepFieldPreset.value.name,
            commitSync = commitSync
        )
    }

    private fun readSystemVolume(): Float {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        return cur.toFloat() / max.toFloat()
    }

    fun refreshMediaVolume() {
        _mediaVolume.value = readSystemVolume()
    }

    fun setMediaVolume(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        _mediaVolume.value = clamped
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = (clamped * max).toInt().coerceIn(0, max)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
    }

    fun startSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _sleepTimerRemainingSec.value = null
            return
        }
        sleepTimerJob = viewModelScope.launch {
            var remaining = minutes * 60
            while (remaining > 0 && isActive) {
                _sleepTimerRemainingSec.value = remaining
                delay(1000L)
                remaining--
            }
            _sleepTimerRemainingSec.value = null
            mediaController?.pause()
        }
    }

    fun deleteSong(song: SongEntity, onNeedPermission: ((android.content.IntentSender) -> Unit)? = null, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            val uri = Uri.parse(song.uriString)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val rows = getApplication<Application>().contentResolver.delete(uri, null, null)
                    if (rows > 0) {
                        onSongRemovedLocally(song)
                        onDeleted()
                    } else {
                        val pi = MediaStore.createDeleteRequest(
                            getApplication<Application>().contentResolver,
                            listOf(uri)
                        )
                        onNeedPermission?.invoke(pi.intentSender)
                    }
                } else {
                    getApplication<Application>().contentResolver.delete(uri, null, null)
                    onSongRemovedLocally(song)
                    onDeleted()
                }
            } catch (secEx: SecurityException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && secEx is android.app.RecoverableSecurityException) {
                    onNeedPermission?.invoke(secEx.userAction.actionIntent.intentSender)
                } else {
                    // Fallback: remove from local database view
                    onSongRemovedLocally(song)
                    onDeleted()
                }
            } catch (_: Exception) {
                onSongRemovedLocally(song)
                onDeleted()
            }
        }
    }

    fun confirmSongDeletedFromDevice(song: SongEntity) {
        viewModelScope.launch {
            onSongRemovedLocally(song)
        }
    }

    private suspend fun onSongRemovedLocally(song: SongEntity) {
        val currentIdx = _queue.value.indexOfFirst { it.id == song.id }
        val updatedQueue = _queue.value.filterNot { it.id == song.id }
        _queue.value = updatedQueue
        if (_currentSongId.value == song.id) {
            if (updatedQueue.isNotEmpty()) {
                val nextSong = updatedQueue[currentIdx.coerceAtMost(updatedQueue.lastIndex)]
                playSong(nextSong, updatedQueue)
            } else {
                mediaController?.stop()
                mediaController?.clearMediaItems()
                _currentSongId.value = null
            }
        }
        repository.deleteSongFromDb(song.id)
        persistPlaybackStateNow(commitSync = false)
    }

    private fun updateCurrentSongFromMediaItem(mediaItem: MediaItem?, recordHistory: Boolean = true) {
        val id = mediaItem?.mediaId?.toLongOrNull() ?: return
        _currentSongId.value = id
        val song = allSongs.value.find { it.id == id } ?: _queue.value.find { it.id == id }
        if (song != null && recordHistory) {
            viewModelScope.launch {
                repository.recordPlay(song.id)
            }
        }
    }

    override fun onCleared() {
        flushPersistedState(commitSync = true)
        sleepTimerJob?.cancel()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        super.onCleared()
    }
}
