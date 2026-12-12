package app.lensly.ui.theme

import androidx.compose.animation.core.spring

/**
 * Lumen's motion, section 3.1 of the Phase 2.8 design. Springs move things, easings fade and tint them, and the durations are in milliseconds.
 * For a `Dp`, `IntOffset` or `Rect` value, call `spring<T>` with the same damping ratio and stiffness. Read these values in a layout or
 * draw lambda, never in composition (section 3.7).
 */
object LumenMotion {
    /**
     * Bounds, container transforms, slides and the navigation spring. Critically damped, so it never overshoots: 90% by about 195 ms, within 2% by
     * about 290 ms (the Exodus teardown target).
     */
    val spatial = spring<Float>(dampingRatio = 1.00f, stiffness = 400f)

    /** Press scale and its release, chips and odometer digits. Critically damped: within 2% by about 150 ms. */
    val spatialFast = spring<Float>(dampingRatio = 1.00f, stiffness = 1500f)

    /** The success check, the ring closing and the orb's pop. */
    val bouncy = spring<Float>(dampingRatio = 0.62f, stiffness = 420f)

    /** Alpha and colour. The damping is 1, so they never overshoot. */
    val effects = spring<Float>(dampingRatio = 1.00f, stiffness = 1600f)

}
