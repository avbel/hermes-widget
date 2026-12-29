package com.hermes.widget

import com.hermes.widget.core.model.WidgetOverflowMode
import com.hermes.widget.render.OverflowScaler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverflowScalerTest {
    @Test
    fun autoModeScalesDownToPointEightThenClips() {
        val fits = OverflowScaler.resolve(naturalHeightDp = 120f, availableHeightDp = 140f, mode = WidgetOverflowMode.AUTO)
        assertEquals(1.0f, fits.scale, 0.001f)
        assertFalse(fits.clipped)

        val scaled = OverflowScaler.resolve(naturalHeightDp = 125f, availableHeightDp = 105f, mode = WidgetOverflowMode.AUTO)
        assertEquals(0.80f, scaled.scale, 0.001f)
        assertFalse(scaled.clipped)

        val clipped = OverflowScaler.resolve(naturalHeightDp = 220f, availableHeightDp = 100f, mode = WidgetOverflowMode.AUTO)
        assertEquals(0.80f, clipped.scale, 0.001f)
        assertTrue(clipped.clipped)
    }

    @Test
    fun fitModeScalesDownToHalf() {
        val fit = OverflowScaler.resolve(naturalHeightDp = 200f, availableHeightDp = 105f, mode = WidgetOverflowMode.FIT)
        assertEquals(0.50f, fit.scale, 0.001f)
        assertFalse(fit.clipped)
    }

    @Test
    fun truncateModeNeverScales() {
        val res = OverflowScaler.resolve(naturalHeightDp = 200f, availableHeightDp = 100f, mode = WidgetOverflowMode.TRUNCATE)
        assertEquals(1.0f, res.scale, 0.001f)
        assertTrue(res.clipped)
    }
}
