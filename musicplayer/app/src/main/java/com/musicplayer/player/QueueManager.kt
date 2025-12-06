package com.musicplayer.player

import com.musicplayer.domain.model.Track
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

enum class RepeatMode {
    OFF,      // No repeat
    ONE,      // Repeat current track
    ALL       // Repeat entire queue
}

data class QueueState(
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val shuffled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val originalQueue: List<Track> = emptyList()
) {
    val currentTrack: Track? get() = queue.getOrNull(currentIndex)
    val hasNext: Boolean get() = when (repeatMode) {
        RepeatMode.OFF -> currentIndex < queue.size - 1
        RepeatMode.ONE, RepeatMode.ALL -> queue.isNotEmpty()
    }
    val hasPrevious: Boolean get() = currentIndex > 0 || repeatMode != RepeatMode.OFF
}

@Singleton
class QueueManager @Inject constructor() {

    private val _queueState = MutableStateFlow(QueueState())
    val queueState: StateFlow<QueueState> = _queueState.asStateFlow()

    /**
     * Set a new queue and start playing from the specified index
     */
    fun setQueue(tracks: List<Track>, startIndex: Int = 0) {
        _queueState.value = QueueState(
            queue = tracks,
            currentIndex = startIndex.coerceIn(0, tracks.size - 1),
            shuffled = false,
            originalQueue = tracks
        )
    }

    /**
     * Toggle shuffle mode using Fisher-Yates algorithm
     */
    fun toggleShuffle() {
        val current = _queueState.value
        
        if (current.shuffled) {
            // Unshuffle - restore original order
            val currentTrack = current.currentTrack
            val newIndex = if (currentTrack != null) {
                current.originalQueue.indexOf(currentTrack)
            } else {
                0
            }
            
            _queueState.value = current.copy(
                queue = current.originalQueue,
                currentIndex = newIndex.coerceAtLeast(0),
                shuffled = false
            )
        } else {
            // Shuffle using Fisher-Yates algorithm
            val currentTrack = current.currentTrack
            val shuffledList = current.queue.toMutableList()
            
            // Fisher-Yates shuffle
            for (i in shuffledList.size - 1 downTo 1) {
                val j = Random.nextInt(i + 1)
                val temp = shuffledList[i]
                shuffledList[i] = shuffledList[j]
                shuffledList[j] = temp
            }

            // Find new index of current track
            val newIndex = if (currentTrack != null) {
                shuffledList.indexOf(currentTrack)
            } else {
                0
            }

            _queueState.value = current.copy(
                queue = shuffledList,
                currentIndex = newIndex.coerceAtLeast(0),
                shuffled = true
            )
        }
    }

    /**
     * Cycle through repeat modes: OFF -> ALL -> ONE -> OFF
     */
    fun toggleRepeatMode() {
        val current = _queueState.value
        val newMode = when (current.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        _queueState.value = current.copy(repeatMode = newMode)
    }

    /**
     * Move to next track
     */
    fun next(): Track? {
        val current = _queueState.value
        
        when (current.repeatMode) {
            RepeatMode.ONE -> {
                // Stay on current track
                return current.currentTrack
            }
            RepeatMode.ALL -> {
                // Loop to beginning if at end
                val newIndex = if (current.currentIndex >= current.queue.size - 1) {
                    0
                } else {
                    current.currentIndex + 1
                }
                _queueState.value = current.copy(currentIndex = newIndex)
                return current.queue.getOrNull(newIndex)
            }
            RepeatMode.OFF -> {
                // Stop at end
                if (current.currentIndex < current.queue.size - 1) {
                    val newIndex = current.currentIndex + 1
                    _queueState.value = current.copy(currentIndex = newIndex)
                    return current.queue.getOrNull(newIndex)
                }
                return null
            }
        }
    }

    /**
     * Move to previous track
     */
    fun previous(): Track? {
        val current = _queueState.value
        
        if (current.currentIndex > 0) {
            val newIndex = current.currentIndex - 1
            _queueState.value = current.copy(currentIndex = newIndex)
            return current.queue.getOrNull(newIndex)
        } else if (current.repeatMode == RepeatMode.ALL) {
            // Loop to end
            val newIndex = current.queue.size - 1
            _queueState.value = current.copy(currentIndex = newIndex)
            return current.queue.getOrNull(newIndex)
        }
        
        return null
    }

    /**
     * Jump to specific track in queue
     */
    fun jumpTo(index: Int) {
        val current = _queueState.value
        if (index in current.queue.indices) {
            _queueState.value = current.copy(currentIndex = index)
        }
    }

    /**
     * Add track to end of queue
     */
    fun addToQueue(track: Track) {
        val current = _queueState.value
        val newQueue = current.queue + track
        _queueState.value = current.copy(
            queue = newQueue,
            originalQueue = if (current.shuffled) current.originalQueue + track else newQueue
        )
    }

    /**
     * Add track to play next
     */
    fun addNext(track: Track) {
        val current = _queueState.value
        val insertIndex = current.currentIndex + 1
        val newQueue = current.queue.toMutableList().apply {
            add(insertIndex, track)
        }
        _queueState.value = current.copy(queue = newQueue)
    }

    /**
     * Remove track from queue
     */
    fun removeAt(index: Int) {
        val current = _queueState.value
        if (index !in current.queue.indices) return

        val newQueue = current.queue.toMutableList().apply { removeAt(index) }
        val newIndex = when {
            newQueue.isEmpty() -> -1
            index < current.currentIndex -> current.currentIndex - 1
            index == current.currentIndex -> current.currentIndex.coerceAtMost(newQueue.size - 1)
            else -> current.currentIndex
        }

        _queueState.value = current.copy(
            queue = newQueue,
            currentIndex = newIndex
        )
    }

    /**
     * Move track in queue
     */
    fun moveItem(from: Int, to: Int) {
        val current = _queueState.value
        if (from !in current.queue.indices || to !in current.queue.indices) return

        val newQueue = current.queue.toMutableList()
        val item = newQueue.removeAt(from)
        newQueue.add(to, item)

        val newIndex = when (current.currentIndex) {
            from -> to
            in (minOf(from, to)..maxOf(from, to)) -> {
                if (from < to) current.currentIndex - 1 else current.currentIndex + 1
            }
            else -> current.currentIndex
        }

        _queueState.value = current.copy(
            queue = newQueue,
            currentIndex = newIndex
        )
    }

    /**
     * Clear the queue
     */
    fun clear() {
        _queueState.value = QueueState()
    }
}

