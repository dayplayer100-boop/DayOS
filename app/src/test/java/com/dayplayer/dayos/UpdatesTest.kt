package com.dayplayer.dayos

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdatesTest {
    @Test fun commitWirdLesbar() = assertEquals("Neues Update-Fenster\n• Symbol oben\n• App bleibt offen",
        Updates.clean("Neues Update-Fenster (#2)\r\n\r\n- Symbol oben\r\n* App bleibt offen\r\n\r\nCo-authored-by: X <x@y.z>"))
}
