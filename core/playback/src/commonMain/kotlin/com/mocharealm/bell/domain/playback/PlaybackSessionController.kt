// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ListeningEntry
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.PlaybackHistoryEntry
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SyncPlayAction
import com.mocharealm.bell.domain.repository.AppDebugLog
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PlaybackSessionStart(
    val history: List<PlaybackHistoryEntry>,
    val context: String?,
    val manualQueueCount: Int,
    val audio: AudioSnapshot,
    val revision: Long,
    val recovering: Boolean,
)

data class PlaybackNativeTransition(
    val history: List<PlaybackHistoryEntry>,
    val current: Item,
    val audio: AudioSnapshot,
)

data class PlaybackPlanningOptions(
    val autoPlay: Boolean,
    val autoMix: Boolean,
    val repeat: Boolean,
    val repeatOne: Boolean,
    val shuffle: Boolean,
    val syncPlayActive: Boolean,
)

/** Owns track startup, queue replacement, playback revisions, and startup cancellation. */
class PlaybackSessionController(
    private val scope: CoroutineScope,
    private val queue: PlaybackQueueController,
    private val runtime: PlaybackRuntimeController,
    private val syncPlay: SyncPlayPlaybackCoordinator,
    private val session: () -> Session?,
    private val nextKey: () -> Long,
    private val stateHolder: PlaybackSessionStateHolder = PlaybackSessionStateHolder(),
    private val contextForQueue: (List<Item>, Int) -> String?,
    private val source: suspend (Session, Item) -> PlaybackSource,
    private val onQueueChanged: (Boolean) -> Unit,
    private val onStarting: (PlaybackSessionStart) -> Unit,
    private val onLyricsRequested: (Session, Item, Long) -> Unit,
    private val onStarted: (Item, Long) -> Unit,
    private val onFailed: (Exception, Long) -> Unit,
    private val onAudioChanged: (AudioSnapshot) -> Unit,
    private val onNativeTransition: (PlaybackNativeTransition) -> Unit,
    private val onRecoveryFailed: (AudioSnapshot) -> Unit,
    private val autoPlay: () -> Boolean,
    private val repeat: () -> Boolean,
    private val continuationCandidates: suspend (Session, Item) -> List<Item>,
    private val onQueueExtended: () -> Unit,
    private val onAccountChanged: () -> Unit,
    private val planningOptions: () -> PlaybackPlanningOptions,
    private val isBuffering: () -> Boolean,
    private val prefetch: suspend (Session, Item) -> Unit,
    private val prepareTransition: suspend (Session, Item, Long) -> Unit,
    private val onEngineSample: (AudioSnapshot) -> Unit,
    private val automaticNext: () -> Unit,
    private val report: (String) -> Unit,
    private val persistPlayback: () -> Job,
    private val diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
) {
    val state = stateHolder.state

    fun updateState(update: (PlaybackSessionState) -> PlaybackSessionState) =
        stateHolder.update(update)

    fun replaceState(state: PlaybackSessionState) = stateHolder.replace(state)

    fun clearHistory() = stateHolder.update { it.copy(history = emptyList()) }

    fun toggleAutoPlay(): Boolean {
        stateHolder.update { it.copy(autoPlay = !it.autoPlay) }
        return state.value.autoPlay
    }

    fun setAutoPlay(enabled: Boolean) = stateHolder.update { it.copy(autoPlay = enabled) }

    fun setAutoMix(enabled: Boolean) = stateHolder.update { it.copy(autoMix = enabled) }

    fun toggleAutoMix(): Boolean {
        stateHolder.update { it.copy(autoMix = !it.autoMix) }
        return state.value.autoMix
    }

    fun toggleAutoPlayCommand() {
        if (syncPlay.route(ListeningCommand.AutoPlay)) return
        toggleAutoPlay()
        extendQueue()
        persistPlayback()
    }

    fun toggleAutoMixCommand() {
        if (syncPlay.route(ListeningCommand.AutoMix)) return
        runtime.setAutoMix(toggleAutoMix())
        invalidatePlan()
        persistPlayback()
    }

    fun setPlaybackModes(shuffle: Boolean, repeat: Boolean, repeatOne: Boolean) =
        stateHolder.update {
            it.copy(shuffle = shuffle, repeat = repeat, repeatOne = repeatOne)
        }

    fun setLyrics(lyrics: LyricDocument) = stateHolder.update { it.copy(lyrics = lyrics) }

    fun restoreSession(state: PlaybackSessionState) {
        stateHolder.replace(state)
    }

    fun restoreCheckpoint(
        checkpoint: PlaybackCheckpoint,
        lyrics: LyricDocument,
        autoMix: Boolean = checkpoint.autoMix,
    ): Boolean {
        if (
            checkpoint.index !in checkpoint.queue.indices ||
                queue.state.value.currentIndex in checkpoint.queue.indices
        )
            return false

        restoredPending = true
        val item = checkpoint.queue[checkpoint.index]
        runtime.publish(
            AudioSnapshot(
                if (item.durationMs > 0) checkpoint.positionMs.coerceIn(0, item.durationMs)
                else checkpoint.positionMs.coerceAtLeast(0),
                item.durationMs,
                true,
                revision = revision,
            )
        )
        val restoredKeys =
            checkpoint.queueKeys.takeIf { it.size == checkpoint.queue.size }
                ?: queue.keys(checkpoint.queue.size)
        queue.advanceKeyPast(restoredKeys.maxOrNull() ?: 0L)
        val history =
            checkpoint.history
                ?: checkpoint.queue.take(checkpoint.index).zip(queue.keys(checkpoint.index)).map {
                    (historyItem, key) ->
                    PlaybackHistoryEntry(key, historyItem)
                }
        queue.advanceKeyPast(history.maxOfOrNull { it.key } ?: 0L)
        queue.replace(
            PlaybackQueueState(
                checkpoint.queue,
                restoredKeys,
                checkpoint.index,
                checkpoint.manualQueueCount.coerceIn(
                    0,
                    checkpoint.queue.size - checkpoint.index - 1,
                ),
            )
        )
        queue.setShuffleOrder(checkpoint.unshuffledKeys)
        runtime.setAutoMix(autoMix)
        restoreSession(
            PlaybackSessionState(
                history = history,
                queueContext = checkpoint.context,
                autoPlay = checkpoint.autoPlay,
                autoMix = autoMix,
                buffering = false,
                shuffle = checkpoint.shuffle,
                repeat = checkpoint.repeat,
                repeatOne = checkpoint.repeatOne,
                lyrics = lyrics,
            )
        )
        return true
    }

    fun setBuffering(buffering: Boolean) = stateHolder.update { it.copy(buffering = buffering) }

    var revision: Long = 0
        private set

    var restoredPending: Boolean = false

    private var completedRevision: Long = -1

    private var recoveryKey: Long? = null
    private var recoveryAttempts = 0
    private var nativeTransitions = 0L
    private var continuationJob: Job? = null
    private var continuationKey: Pair<Long?, Long?>? = null
    private var awaitingContinuation = false
    private var monitorJob: Job? = null
    private var transitionJob: Job? = null
    private var plannedKey: PlaybackPlanKey? = null

    private data class PlaybackPlanKey(
        val items: List<Item>,
        val index: Int,
        val shuffle: Boolean,
        val repeat: Boolean,
        val repeatOne: Boolean,
    )

    fun startMonitoring() {
        if (monitorJob?.isActive == true) return
        monitorJob = scope.launch {
            var reports = 0
            while (true) {
                kotlinx.coroutines.delay(100)
                val current = queue.state.value
                if (
                    current.currentIndex !in current.items.indices ||
                        isBuffering() ||
                        restoredPending
                )
                    continue
                val sampledRevision = revision
                val snapshot =
                    withContext(Dispatchers.IO) { runtime.snapshot() }
                        .copy(revision = sampledRevision)
                if (sampledRevision != revision) continue
                if (handleFailure(snapshot)) continue
                if (handleNativeTransition(snapshot)) continue

                runtime.publish(snapshot)
                onEngineSample(snapshot)
                if (snapshot.ended && !isCompleted()) {
                    markCompleted()
                    automaticNext()
                }
                planUpcomingTransition(snapshot)
                extendQueue()
                if (++reports >= 100) {
                    reports = 0
                    report("/Progress")
                }
            }
        }
    }

    fun invalidatePlan() {
        plannedKey = null
        transitionJob?.cancel()
        runtime.cancelTransition()
    }

    private fun planUpcomingTransition(snapshot: AudioSnapshot) {
        val current = queue.state.value
        val options = planningOptions()
        val item = current.items.getOrNull(current.currentIndex) ?: return
        val lead = minOf(maxOf(90_000L, snapshot.durationMs / 2), snapshot.durationMs * 4 / 5)
        if (
            snapshot.paused ||
                snapshot.buffering ||
                snapshot.durationMs <= 0 ||
                snapshot.durationMs - snapshot.positionMs > lead
        )
            return
        val key =
            PlaybackPlanKey(
                current.items,
                current.currentIndex,
                options.shuffle,
                options.repeat,
                options.repeatOne,
            )
        if (plannedKey == key) return
        plannedKey = key
        val index =
            PlaybackQueueEditor.nextIndex(
                current.currentIndex,
                current.items.size,
                options.repeat,
                options.repeatOne,
                automatic = true,
            ) ?: return
        val activeSession = session() ?: return
        val nextItem = current.items.getOrNull(index) ?: return
        if (options.syncPlayActive || index == current.currentIndex) return
        val entryKey = current.keys.getOrNull(index) ?: return
        transitionJob = scope.launch {
            try {
                prefetch(activeSession, nextItem)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {}
            if (options.autoMix && plannedKey == key)
                try {
                    prepareTransition(activeSession, nextItem, entryKey)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {}
        }
    }

    private var listeningSeed: List<Item>? = null
    private val listeningKeys = mutableMapOf<String, Long>()

    private var playJob: Job? = null

    fun advanceRevision(): Long {
        revision++
        return revision
    }

    fun markCompleted() {
        completedRevision = revision
    }

    fun isCompleted(): Boolean = completedRevision == revision

    fun handleFailure(snapshot: AudioSnapshot): Boolean {
        val current = queue.state.value
        val key = current.keys.getOrNull(current.currentIndex)
        if (key != recoveryKey) {
            recoveryKey = key
            recoveryAttempts = 0
        }
        if (!snapshot.failed || snapshot.paused) return false
        if (recoveryAttempts < 2) {
            recoveryAttempts++
            play(current.items, current.currentIndex, snapshot.positionMs, recovering = true)
        } else {
            diagnostics.record(DiagnosticCode.PlaybackRecoveryFailed)
            cancelPendingPlay()
            runtime.pauseEngine(true)
            val stopped = snapshot.copy(paused = true, buffering = false)
            runtime.publish(stopped)
            setBuffering(false)
            onAudioChanged(stopped)
            onRecoveryFailed(stopped)
        }
        return true
    }

    fun handleNativeTransition(snapshot: AudioSnapshot): Boolean {
        if (snapshot.transitionCount <= nativeTransitions) return false
        nativeTransitions = snapshot.transitionCount
        val currentQueue = queue.state.value
        val index = currentQueue.keys.indexOf(snapshot.nativeEntryKey)
        if (index < 0) {
            play(currentQueue.items, currentQueue.currentIndex, runtime.playback.value.positionMs)
            return true
        }
        invalidatePlan()
        report("/Stopped")
        val transitionRevision = advanceRevision()
        val sample = snapshot.copy(revision = transitionRevision)
        val current = currentQueue.items[index]
        val previous = state.value
        val history =
            currentQueue.items.getOrNull(currentQueue.currentIndex)?.let { item ->
                (previous.history + PlaybackHistoryEntry(nextKey(), item)).takeLast(200)
            } ?: previous.history
        queue.replace(
            currentQueue.copy(
                currentIndex = index,
                manualCount =
                    (currentQueue.manualCount -
                            (index - currentQueue.currentIndex).coerceAtLeast(0))
                        .coerceAtLeast(0),
            )
        )
        runtime.publish(sample)
        stateHolder.update { it.copy(history = history, lyrics = LyricDocument()) }
        onNativeTransition(PlaybackNativeTransition(history, current, sample))
        session()?.let { onLyricsRequested(it, current, revision) }
        report("")
        return true
    }

    fun requestContinuation() {
        awaitingContinuation = true
        extendQueue()
    }

    fun extendQueue() {
        val current = queue.state.value
        val activeSession = session() ?: return
        val item = current.items.getOrNull(current.currentIndex) ?: return
        if (
            !autoPlay() ||
                repeat() ||
                current.items.size - current.currentIndex > 4 ||
                continuationJob?.isActive == true
        )
            return
        val key = current.keys.getOrNull(current.currentIndex) to current.keys.lastOrNull()
        if (key == continuationKey) return
        continuationKey = key
        continuationJob = scope.launch {
            val candidates =
                try {
                    continuationCandidates(activeSession, item)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            val latest = queue.state.value
            if (session() != activeSession || !autoPlay() || latest.keys.lastOrNull() != key.second)
                return@launch
            val existing = latest.items.map { it.id }.toSet()
            val added = candidates.filter { it.id !in existing }.distinctBy { it.id }
            if (added.isNotEmpty()) {
                queue.replace(
                    latest.copy(
                        items = latest.items + added,
                        keys = latest.keys + List(added.size) { nextKey() },
                    )
                )
                invalidatePlan()
                onQueueExtended()
                if (awaitingContinuation) {
                    awaitingContinuation = false
                    val updated = queue.state.value
                    play(updated.items, updated.currentIndex + 1)
                }
            } else if (awaitingContinuation) {
                awaitingContinuation = false
                runtime.pauseEngine(true)
            }
        }
    }

    fun cancelContinuation() {
        continuationJob?.cancel()
        continuationJob = null
        continuationKey = null
        awaitingContinuation = false
    }

    fun seedListeningQueue(items: List<Item>) {
        listeningSeed = items
    }

    suspend fun applyRemoteQueue(
        entries: List<ListeningEntry>,
        index: Int,
        positionMs: Long,
        changed: Boolean,
        resolveItems: suspend (Session, List<ListeningEntry>, List<Item>) -> List<Item>,
        awaitReady: suspend () -> Unit,
        onApplied: (Boolean) -> Unit,
    ) {
        val activeSession = session() ?: return
        invalidatePlan()
        cancelContinuation()
        recoveryKey = null
        recoveryAttempts = 0
        nativeTransitions = 0
        val seed = listeningSeed.orEmpty()
        if (entries.isEmpty() && seed.isNotEmpty()) return
        val items = resolveItems(activeSession, entries, seed)
        listeningSeed = null
        val keys = entries.map { entry -> listeningKeys.getOrPut(entry.id) { nextKey() } }
        onQueueChanged(false)
        runtime.setAutoMix(false)
        if (index !in items.indices) {
            cancelPendingPlay()
            runtime.stopEngine()
            runtime.publish(AudioSnapshot())
            queue.replace(PlaybackQueueState(items, keys, -1, 0))
            onApplied(false)
            return
        }
        if (changed) {
            play(items, index, positionMs)
            awaitReady()
            withContext(Dispatchers.IO) { runtime.pauseEngine(true) }
        }
        queue.replace(
            PlaybackQueueState(items, keys, index, (items.size - index - 1).coerceAtLeast(0))
        )
        val sample = withContext(Dispatchers.IO) { runtime.snapshot() }.copy(revision = revision)
        runtime.publish(sample)
        onApplied(true)
    }

    suspend fun applyRemoteCommand(
        command: SyncPlayAction,
        positionMs: Long?,
        onApplied: (AudioSnapshot) -> Unit,
    ) {
        if (positionMs != null)
            withContext(Dispatchers.IO) { runtime.seekEngine(positionMs.coerceAtLeast(0)) }
        when (command) {
            SyncPlayAction.Pause,
            SyncPlayAction.Stop -> runtime.pauseEngine(true)
            SyncPlayAction.Unpause -> runtime.pauseEngine(false)
            else -> Unit
        }
        if (command == SyncPlayAction.Stop) {
            runtime.stopEngine()
            queue.replace(PlaybackQueueState(emptyList(), emptyList(), -1, 0))
            invalidatePlan()
            cancelContinuation()
        }
        val sample =
            withContext(Dispatchers.IO) { runtime.snapshot() }.copy(revision = advanceRevision())
        runtime.publish(sample)
        onApplied(sample)
    }

    fun setPaused(paused: Boolean) {
        if (syncPlay.route(ListeningCommand.SetPaused(paused))) return
        val current = queue.state.value
        if (!paused && runtime.playback.value.failed) {
            play(
                current.items,
                current.currentIndex,
                runtime.playback.value.positionMs,
                recovering = true,
            )
            return
        }
        if (restoredPending) {
            if (!paused)
                play(current.items, current.currentIndex, runtime.playback.value.positionMs)
            return
        }
        if (
            !paused &&
                completedRevision == revision &&
                current.currentIndex in current.items.indices
        ) {
            play(current.items, current.currentIndex)
            return
        }
        scope.launch {
            val sample =
                withContext(Dispatchers.IO) {
                        runtime.pauseEngine(paused)
                        runtime.snapshot()
                    }
                    .copy(revision = revision)
            runtime.publish(sample)
            onAudioChanged(sample)
            report("/Progress")
        }
    }

    fun toggle() {
        if (syncPlay.route(ListeningCommand.Toggle)) return
        setPaused(!runtime.playback.value.paused)
    }

    fun seek(positionMs: Long) {
        if (syncPlay.route(ListeningCommand.Seek(positionMs))) return
        if (restoredPending) {
            val nextRevision = advanceRevision()
            val audio = runtime.playback.value
            val sample =
                audio.copy(
                    positionMs = positionMs.coerceIn(0, audio.durationMs.coerceAtLeast(0)),
                    revision = nextRevision,
                )
            runtime.publish(sample)
            onAudioChanged(sample)
            persistPlayback()
            return
        }
        val expectedRevision = advanceRevision()
        scope.launch {
            val sample =
                withContext(Dispatchers.IO) {
                        runtime.seekEngine(positionMs.coerceAtLeast(0))
                        runtime.snapshot()
                    }
                    .copy(revision = expectedRevision)
            runtime.publish(sample)
            onAudioChanged(sample)
            report("/Progress")
        }
    }

    fun play(
        items: List<Item>,
        index: Int = 0,
        positionMs: Long = 0,
        recovering: Boolean = false,
    ) {
        if (syncPlay.route(ListeningCommand.Play(items, index, positionMs))) return
        if (index !in items.indices) return

        val previousQueue = queue.state.value
        val previousProjection = state.value
        val sameQueue =
            items.size == previousQueue.items.size &&
                items.indices.all { items[it].id == previousQueue.items[it].id }
        val keys =
            if (sameQueue && previousQueue.keys.size == items.size) previousQueue.keys
            else List(items.size) { nextKey() }
        val currentIndex = previousQueue.currentIndex
        val previousCurrent = previousQueue.items.getOrNull(currentIndex)
        val history =
            if (previousCurrent != null && (!sameQueue || index != currentIndex))
                (previousProjection.history + PlaybackHistoryEntry(nextKey(), previousCurrent))
                    .takeLast(200)
            else previousProjection.history
        val manualCount =
            if (sameQueue)
                (previousQueue.manualCount - (index - currentIndex).coerceAtLeast(0)).coerceAtLeast(
                    0
                )
            else 0
        val context =
            if (sameQueue) previousProjection.queueContext else contextForQueue(items, index)

        invalidatePlan()
        onQueueChanged(sameQueue)
        cancelContinuation()
        if (!recovering) {
            recoveryKey = null
            recoveryAttempts = 0
        }
        nativeTransitions = 0
        playJob?.cancel()
        if (!restoredPending) report("/Stopped")
        restoredPending = false
        advanceRevision()
        val waiting =
            if (recovering)
                runtime.playback.value.copy(buffering = true, revision = revision, failed = false)
            else AudioSnapshot(revision = revision)
        runtime.publish(waiting)
        queue.replace(PlaybackQueueState(items, keys, index, manualCount))
        stateHolder.update {
            it.copy(
                history = history,
                queueContext = context,
                buffering = true,
                lyrics = if (recovering) it.lyrics else LyricDocument(),
            )
        }
        onStarting(
            PlaybackSessionStart(
                history = history,
                context = context,
                manualQueueCount = manualCount,
                audio = waiting,
                revision = revision,
                recovering = recovering,
            )
        )

        val activeSession = session() ?: return
        val item = items[index]
        onLyricsRequested(activeSession, item, revision)
        val expectedRevision = revision
        playJob = scope.launch {
            try {
                AppDebugLog.d("Playback", "play(${item.id}) resolving source...")
                val source = source(activeSession, item)
                if (session() != activeSession) return@launch
                AppDebugLog.d("Playback", "play(${item.id}) starting engine...")
                runtime.play(source, item.durationMs)
                if (positionMs > 0)
                    withContext(Dispatchers.IO) {
                        runtime.seekEngine(
                            positionMs.coerceAtMost(item.durationMs.coerceAtLeast(positionMs))
                        )
                    }
                val sample =
                    withContext(Dispatchers.IO) { runtime.snapshot() }
                        .copy(revision = expectedRevision)
                if (session() != activeSession) return@launch
                runtime.publish(sample)
                setBuffering(false)
                AppDebugLog.d("Playback", "play(${item.id}) ready pos=${sample.positionMs} paused=${sample.paused}")
                onStarted(item, expectedRevision)
                report("")
                diagnostics.record(DiagnosticCode.PlaybackStarted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (session() != activeSession) return@launch
                AppDebugLog.e("Playback", "play(${item.id}) failed", e)
                diagnostics.record(DiagnosticCode.PlaybackStartFailure, e::class.simpleName)
                setBuffering(false)
                onFailed(e, expectedRevision)
            }
        }
    }

    fun cancelPendingPlay() {
        playJob?.cancel()
        playJob = null
    }

    fun resetForAccountChange() {
        cancelPendingPlay()
        cancelContinuation()
        stateHolder.replace(PlaybackSessionState())
        restoredPending = false
        completedRevision = -1
        recoveryKey = null
        recoveryAttempts = 0
        nativeTransitions = 0
        invalidatePlan()
        runtime.stopEngine()
        queue.replace(PlaybackQueueState(emptyList(), emptyList(), -1, 0))
        advanceRevision()
        runtime.publish(AudioSnapshot(revision = revision))
        onAccountChanged()
    }

    fun invalidate() {
        cancelPendingPlay()
        cancelContinuation()
        advanceRevision()
    }
}
