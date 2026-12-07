package com.yushosei.newpipe

import com.yushosei.newpipe.extractor.NewPipe
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PublishedLibraryTest {
    @Test
    fun extractorIsLoadedFromThePublishedJar() {
        val version = assertNotNull(System.getProperty("newpipe.expectedVersion"))
        val location = assertNotNull(NewPipe::class.java.protectionDomain.codeSource).location
        assertTrue(
            location.path.contains("/io.github.yushosei/newpipe-extractor-kmp") &&
                location.path.contains("/$version/") && location.path.endsWith(".jar"),
            "Expected the published $version artifact, but loaded $location"
        )
        println("Verified published extractor artifact: $location")
    }
}
