package com.supernova.launcher.ui

import android.util.DisplayMetrics
import android.view.View
import android.view.animation.Interpolator
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SnapHelper
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

// Home page settles. A release carries on from the finger's own speed via
// SwipeSettle instead of jumping into a quintic ease-out (whether triggered as
// a fling or by SnapHelper after a standstill release), softening the initial
// snap while keeping fast flings crisp (#188). `durationMs` and `QuinticOut`
// remain for drawer tab swipes.
internal object PageFlingSettle {

    class Settle(val durationMs: Int, val interpolator: Interpolator)

    fun attach(recycler: RecyclerView) {
        val snap = recycler.onFlingListener as? SnapHelper ?: return
        var ownSettle = false
        var fromDrag = false
        recycler.onFlingListener = object : RecyclerView.OnFlingListener() {
            override fun onFling(velocityX: Int, velocityY: Int): Boolean {
                ownSettle = true
                return try {
                    settle(recycler, snap, velocityX, velocityY)
                } finally {
                    ownSettle = false
                }
            }
        }
        recycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                when (newState) {
                    RecyclerView.SCROLL_STATE_DRAGGING -> fromDrag = true
                    RecyclerView.SCROLL_STATE_SETTLING -> {
                        val replace = fromDrag && !ownSettle &&
                            recyclerView.layoutManager?.isSmoothScrolling != true
                        fromDrag = false
                        if (replace) {
                            ownSettle = true
                            try {
                                snapToTarget(recyclerView, snap)
                            } finally {
                                ownSettle = false
                            }
                        }
                    }
                }
            }
        })
    }

    private fun snapToTarget(recycler: RecyclerView, snap: SnapHelper) {
        val layout = recycler.layoutManager ?: return
        val distance = snap.findSnapView(layout)?.let { snap.calculateDistanceToFinalSnap(layout, it) }
        if (distance != null) {
            val (dx, dy) = distance[0] to distance[1]
            val horizontal = layout.canScrollHorizontally()
            val pageSize = if (horizontal) recycler.width else recycler.height
            val plan = of(abs(if (horizontal) dx else dy), pageSize, velocityPxPerS = 0f)
            if ((dx != 0 || dy != 0) && plan.durationMs > 0) {
                recycler.smoothScrollBy(dx, dy, plan.interpolator, plan.durationMs)
            }
        }
    }

    // RecyclerView only calls this past its minimum fling speed.
    private fun settle(recycler: RecyclerView, snap: SnapHelper, velocityX: Int, velocityY: Int): Boolean {
        val layout = recycler.layoutManager
        val target = layout?.let { snap.findTargetSnapPosition(it, velocityX, velocityY) } ?: RecyclerView.NO_POSITION
        if (layout == null || target == RecyclerView.NO_POSITION) return false
        val targetView = layout.findViewByPosition(target)
        return if (targetView != null) {
            flingToView(recycler, layout, snap, targetView, velocityX, velocityY)
        } else {
            flingAsync(recycler, layout, snap, target, velocityX, velocityY)
            true
        }
    }

    private fun flingToView(
        recycler: RecyclerView,
        layout: RecyclerView.LayoutManager,
        snap: SnapHelper,
        targetView: View,
        velocityX: Int,
        velocityY: Int
    ): Boolean {
        val distance = snap.calculateDistanceToFinalSnap(layout, targetView) ?: return false
        val (dx, dy) = distance[0] to distance[1]
        val horizontal = layout.canScrollHorizontally()
        val pageSize = if (horizontal) recycler.width else recycler.height
        val delta = if (horizontal) dx else dy
        val rawVelocity = if (horizontal) velocityX else velocityY
        val directedVelocity = if (delta >= 0) rawVelocity.toFloat() else -rawVelocity.toFloat()
        val plan = of(abs(delta), pageSize, directedVelocity)
        val start = delta != 0 && plan.durationMs > 0
        if (start) recycler.smoothScrollBy(dx, dy, plan.interpolator, plan.durationMs)
        return start
    }

    private fun flingAsync(
        recycler: RecyclerView,
        layout: RecyclerView.LayoutManager,
        snap: SnapHelper,
        target: Int,
        velocityX: Int,
        velocityY: Int
    ) {
        val horizontal = layout.canScrollHorizontally()
        val pageSize = if (horizontal) recycler.width else recycler.height
        val rawVelocity = if (horizontal) velocityX else velocityY
        val scroller = object : LinearSmoothScroller(recycler.context) {
            override fun onTargetFound(targetView: View, state: RecyclerView.State, action: Action) {
                val distance = snap.calculateDistanceToFinalSnap(layout, targetView) ?: return
                val (dx, dy) = distance[0] to distance[1]
                val delta = if (horizontal) dx else dy
                val directedVelocity = if (delta >= 0) rawVelocity.toFloat() else -rawVelocity.toFloat()
                val plan = of(abs(delta), pageSize, directedVelocity)
                if (plan.durationMs > 0) action.update(dx, dy, plan.durationMs, plan.interpolator)
            }

            override fun calculateSpeedPerPixel(displayMetrics: DisplayMetrics): Float =
                MS_PER_INCH / displayMetrics.densityDpi
        }
        scroller.targetPosition = target
        layout.startSmoothScroll(scroller)
    }

    fun of(distancePx: Int, pageSizePx: Int, velocityPxPerS: Float): Settle {
        if (distancePx <= 0 || pageSizePx <= 0) return Settle(0, instantEnd)
        val spring = SwipeSettle.of(distancePx.toFloat(), velocityPxPerS.coerceAtLeast(0f), NOMINAL_MS)
        return Settle(spring.durationMs.toInt(), spring)
    }

    // The classic pager's snap time: the remaining distance, weighted toward
    // half a page, over the fling's speed (never under a floor), times four;
    // capped at PagerSnapHelper's own ~300ms so no settle gets slower.
    fun durationMs(distancePx: Int, pageSizePx: Int, velocityPxPerS: Float, density: Float): Int {
        if (distancePx <= 0 || pageSizePx <= 0) return 0
        val half = pageSizePx / 2f
        val ratio = (distancePx / (2f * half)).coerceAtMost(1f)
        val weighted = half + half * distanceInfluence(ratio)
        val speed = velocityPxPerS.coerceAtLeast(MIN_SNAP_VELOCITY_DP * density)
        return (SNAP_FACTOR * (MS_PER_S * weighted / speed).roundToInt()).coerceAtMost(MAX_SETTLE_MS)
    }

    private fun distanceInfluence(ratio: Float): Float =
        sin((ratio - HALF) * INFLUENCE * Math.PI.toFloat() / 2f)

    val QuinticOut = Interpolator { t ->
        val u = t - 1f
        u * u * u * u * u + 1f
    }

    private val instantEnd = Interpolator { 1f }

    private const val MS_PER_INCH = 100f
    private const val MS_PER_S = 1000f
    private const val NOMINAL_MS = 450L
    private const val SNAP_FACTOR = 4
    private const val MIN_SNAP_VELOCITY_DP = 1500f
    private const val MAX_SETTLE_MS = 300
    private const val HALF = 0.5f
    private const val INFLUENCE = 0.3f
}
