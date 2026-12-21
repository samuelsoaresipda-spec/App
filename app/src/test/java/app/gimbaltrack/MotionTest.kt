package app.gimbaltrack

import org.junit.Assert.*
import org.junit.Test

class MotionTest {
    @Test fun reverseWithoutOldMomentum() {
        assertTrue(Motion.velocity(1f, -.04f, .05f, .2f) < 0f)
        assertTrue(Motion.velocity(-1f, .04f, .05f, .2f) > 0f)
    }
    @Test fun jitterDoesNotReverse() {
        assertTrue(Motion.velocity(.4f, -.001f, .05f, .2f) > 0f)
    }
    @Test fun limitForecast() {
        assertEquals(.085f, Motion.offset(2f,.15f,200), .0001f)
        assertEquals(-.085f, Motion.offset(-2f,.15f,200), .0001f)
        assertEquals(.03f, Motion.offset(.2f,.05f,100), .0001f)
    }
    @Test fun threeMovingMatches() {
        val c = Confirmation()
        assertFalse(c.add(.5f,.5f,1L))
        assertFalse(c.add(.53f,.5f,50_000_000L))
        assertTrue(c.add(.56f,.5f,100_000_000L))
        c.clear()
        assertFalse(c.add(.56f,.5f,150_000_000L))
    }
    @Test fun rejectJumpAndStale() {
        val c = Confirmation()
        for (i in 1..2) assertFalse(c.add(.1f,.2f,i*50_000_000L))
        assertFalse(c.add(.8f,.2f,150_000_000L))
        assertFalse(c.add(.8f,.2f,200_000_000L))
        assertFalse(c.add(.8f,.2f,600_000_000L))
        assertEquals(1,c.hits)
    }
}
