package com.ritvyom.yashoraReelgenerator.engine.timeline

import androidx.annotation.Keep
import com.ritvyom.yashoraReelgenerator.core.model.CanonicalTimeline
import com.ritvyom.yashoraReelgenerator.core.model.TimelineClipItem
import com.ritvyom.yashoraReelgenerator.core.model.TrackType
import com.ritvyom.yashoraReelgenerator.core.model.VideoClipItem
import java.util.ArrayDeque

@Keep
enum class SnapPointType {
    CLIP_START,
    CLIP_END,
    KEYFRAME,
    MARKER
}

@Keep
data class TimelineSnapPoint(
    val timeUs: Long,
    val type: SnapPointType,
    val label: String
)

@Keep
data class SnapResult(
    val didSnap: Boolean,
    val snappedTimeUs: Long,
    val snapPoint: TimelineSnapPoint? = null
)

object IntelligentSnapEngine {
    fun findSnap(
        requestedTimeUs: Long,
        snapPoints: List<TimelineSnapPoint>,
        toleranceUs: Long = 120_000L,
        enabled: Boolean = true
    ): SnapResult {
        if (!enabled || snapPoints.isEmpty()) {
            return SnapResult(didSnap = false, snappedTimeUs = requestedTimeUs)
        }
        var bestPoint: TimelineSnapPoint? = null
        var bestDiff = Long.MAX_VALUE
        for (pt in snapPoints) {
            val diff = kotlin.math.abs(requestedTimeUs - pt.timeUs)
            if (diff <= toleranceUs && diff < bestDiff) {
                bestDiff = diff
                bestPoint = pt
            }
        }
        return if (bestPoint != null) {
            SnapResult(didSnap = true, snappedTimeUs = bestPoint.timeUs, snapPoint = bestPoint)
        } else {
            SnapResult(didSnap = false, snappedTimeUs = requestedTimeUs)
        }
    }
}

class TimelineUndoRedoManager(private val maxHistorySize: Int = 60) {
    private val undoStack = ArrayDeque<CanonicalTimeline>()
    private val redoStack = ArrayDeque<CanonicalTimeline>()
    private var pendingState: CanonicalTimeline? = null

    fun beginTransaction(actionName: String, state: CanonicalTimeline) {
        pendingState = state
    }

    fun commitTransaction(state: CanonicalTimeline) {
        pendingState?.let {
            if (undoStack.size >= maxHistorySize) undoStack.removeFirst()
            undoStack.addLast(it)
        }
        pendingState = null
        redoStack.clear()
    }

    fun undo(currentState: CanonicalTimeline): CanonicalTimeline? {
        if (undoStack.isEmpty()) return null
        redoStack.addLast(currentState)
        return undoStack.removeLast()
    }

    fun redo(currentState: CanonicalTimeline): CanonicalTimeline? {
        if (redoStack.isEmpty()) return null
        undoStack.addLast(currentState)
        return redoStack.removeLast()
    }

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
}

object ProfessionalClipOperations {
    fun deleteClip(timeline: CanonicalTimeline, clipId: String): CanonicalTimeline {
        val updatedTracks = timeline.tracks.map { track ->
            if (track.type == TrackType.MAIN_VIDEO) {
                var currentStart = 0L
                val remainingClips = mutableListOf<TimelineClipItem>()
                for (c in track.clips) {
                    if (c.id == clipId) continue
                    val clipDuration = c.durationUs
                    val shifted = if (c is VideoClipItem) {
                        c.copy(startTimeUs = currentStart)
                    } else {
                        c
                    }
                    currentStart += clipDuration
                    remainingClips.add(shifted)
                }
                track.copy(clips = remainingClips)
            } else {
                track
            }
        }
        return timeline.copy(tracks = updatedTracks)
    }

    fun splitClip(timeline: CanonicalTimeline, clipId: String, splitTimeUs: Long): CanonicalTimeline {
        val updatedTracks = timeline.tracks.map { track ->
            if (track.type == TrackType.MAIN_VIDEO) {
                val newClips = mutableListOf<TimelineClipItem>()
                for (c in track.clips) {
                    if (c.id == clipId && c is VideoClipItem && splitTimeUs > c.startTimeUs && splitTimeUs < c.startTimeUs + c.durationUs) {
                        val firstPartDur = splitTimeUs - c.startTimeUs
                        val secondPartDur = c.durationUs - firstPartDur
                        val part1 = c.copy(
                            id = "${c.id}_pt1",
                            durationUs = firstPartDur,
                            sourceDurationUs = firstPartDur
                        )
                        val part2 = c.copy(
                            id = "${c.id}_pt2",
                            startTimeUs = splitTimeUs,
                            durationUs = secondPartDur,
                            sourceStartUs = c.sourceStartUs + firstPartDur,
                            sourceDurationUs = secondPartDur
                        )
                        newClips.add(part1)
                        newClips.add(part2)
                    } else {
                        newClips.add(c)
                    }
                }
                track.copy(clips = newClips)
            } else {
                track
            }
        }
        return timeline.copy(tracks = updatedTracks)
    }

    fun duplicateClip(timeline: CanonicalTimeline, clipId: String): CanonicalTimeline {
        val updatedTracks = timeline.tracks.map { track ->
            if (track.type == TrackType.MAIN_VIDEO) {
                val newClips = mutableListOf<TimelineClipItem>()
                var shift = 0L
                for (c in track.clips) {
                    val shiftedClip = if (c is VideoClipItem) {
                        c.copy(startTimeUs = c.startTimeUs + shift)
                    } else {
                        c
                    }
                    newClips.add(shiftedClip)
                    if (c.id == clipId && c is VideoClipItem) {
                        val dup = c.copy(
                            id = "${c.id}_copy_${System.currentTimeMillis()}",
                            startTimeUs = shiftedClip.startTimeUs + c.durationUs
                        )
                        newClips.add(dup)
                        shift += c.durationUs
                    }
                }
                track.copy(clips = newClips)
            } else {
                track
            }
        }
        return timeline.copy(tracks = updatedTracks)
    }
}
