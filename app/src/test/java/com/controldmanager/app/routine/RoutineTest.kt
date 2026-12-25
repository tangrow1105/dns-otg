package com.controldmanager.app.routine

import org.junit.Assert.assertEquals
import org.junit.Test

class RoutineTest {
    private val pause = Routine("a", Routine.Kind.PAUSE, "p1", "Kids", minutes = 60)
    private val switch = Routine("b", Routine.Kind.SWITCH, "p2", "Strict", "e1", "Bedroom TV")

    @Test
    fun `named by what they do`() {
        assertEquals("Pause Kids for 1 h", pause.label)
        assertEquals("Pause Kids for 15 min", pause.copy(minutes = 15).label)
        assertEquals("Bedroom TV to Strict", switch.label)
    }

    @Test
    fun `saved and read back, leaving out what can't be read`() {
        assertEquals(listOf(pause, switch), Routines.parse(Routines.encode(listOf(pause, switch))))
        assertEquals(listOf(pause), Routines.parse(Routines.encode(listOf(pause, switch)).replace("SWITCH", "FUTURE")))
        assertEquals(emptyList<Routine>(), Routines.parse("junk"))
        assertEquals(emptyList<Routine>(), Routines.parse(null))
    }
}
