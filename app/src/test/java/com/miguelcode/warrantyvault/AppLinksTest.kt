package com.miguelcode.warrantyvault

import com.miguelcode.warrantyvault.ui.common.AppLinks
import org.junit.Assert.assertEquals
import org.junit.Test

class AppLinksTest {

    @Test
    fun `store page points to the given package`() {
        assertEquals(
            "https://play.google.com/store/apps/details?id=com.miguelcode.warrantyvault",
            AppLinks.storePage("com.miguelcode.warrantyvault")
        )
    }
}
