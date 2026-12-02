package com.alvispang.mycardsapp.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportResizeTest {
    @Test
    fun canonicalUprightImageDoesNotNeedResize() {
        assertFalse(needsImportResize(512, 768, 0, false))
    }

    @Test
    fun differentDimensionsOrOrientationNeedResize() {
        assertTrue(needsImportResize(1024, 1536, 0, false))
        assertTrue(needsImportResize(512, 767, 0, false))
        assertTrue(needsImportResize(512, 768, 90, false))
        assertTrue(needsImportResize(512, 768, 0, true))
    }

    @Test
    fun onlyExactPrimaryMyCardsFolderIsEditedInPlace() {
        assertTrue(isDefaultCardFolder("com.android.externalstorage.documents", "primary:Pictures/My-Cards"))
        assertFalse(isDefaultCardFolder("com.android.externalstorage.documents", "primary:Pictures/My-Cards/Other"))
        assertFalse(isDefaultCardFolder("com.android.externalstorage.documents", "primary:Pictures/my-cards"))
        assertFalse(isDefaultCardFolder("com.android.externalstorage.documents", "1234-5678:Pictures/My-Cards"))
        assertFalse(isDefaultCardFolder("other.provider", "primary:Pictures/My-Cards"))
        assertFalse(isDefaultCardFolder(null, "primary:Pictures/My-Cards"))
    }
}
