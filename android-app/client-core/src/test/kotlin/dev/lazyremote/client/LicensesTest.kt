package dev.lazyremote.client

import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** SPEC-010 AC-6: what the licenses screen reads from the file written with the third-party notice. */
class LicensesTest {

    private val content = listOf(
        "@component\tandroidx.activity:activity\t1.9.3\tApache-2.0\t",
        "@component\tandroidx.camera:camera-core\t1.4.1\tApache-2.0, BSD License\t",
        "@component\tcom.google.mlkit:common\t18.11.0\tML Kit Terms of Service\t" +
            "https://developers.google.com/ml-kit/terms",
        "@text\tApache-2.0\tApache License 2.0",
        "",
        "                                 Apache License",
        "",
        "   1. Definitions.",
        "@text\tBSD License\tBSD License",
        "Copyright 2011 The LibYuv Project Authors. All rights reserved.",
        "",
    ).joinToString("\n")

    @Test
    fun `components and license texts are read in order`() {
        val licenses = parseLicenses(content)

        assertEquals(
            listOf("androidx.activity:activity", "androidx.camera:camera-core", "com.google.mlkit:common"),
            licenses.components.map { it.name },
        )
        assertEquals("1.4.1", licenses.components[1].version)
        assertEquals(listOf("Apache-2.0", "BSD License"), licenses.components[1].licenses)
        assertNull(licenses.components[0].termsUrl)
        assertEquals("https://developers.google.com/ml-kit/terms", licenses.components[2].termsUrl)
        assertEquals(listOf("Apache-2.0", "BSD License"), licenses.texts.map { it.license })
        assertEquals("Apache License 2.0", licenses.texts[0].title)
        assertEquals("                                 Apache License\n\n   1. Definitions.", licenses.texts[0].text)
    }

    /** The official texts are wrapped for wide pages: on the phone each paragraph flows on its own. */
    @Test
    fun `wrapped lines of a paragraph are joined and short lines kept apart`() {
        val text = listOf(
            "                                 Apache License",
            "                           Version 2.0, January 2004",
            "                        http://www.apache.org/licenses/",
            "",
            "   TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION",
            "",
            "      \"License\" shall mean the terms and conditions for use, reproduction,",
            "      and distribution as defined by Sections 1 through 9 of this document.",
            "",
            "  * Redistributions of source code must retain the above copyright",
            "    notice, this list of conditions and the following disclaimer.",
            "  * Redistributions in binary form must reproduce the above copyright",
            "    notice.",
        ).joinToString("\n")

        assertEquals(
            listOf(
                "Apache License\nVersion 2.0, January 2004\nhttp://www.apache.org/licenses/",
                "TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION",
                "\"License\" shall mean the terms and conditions for use, reproduction, " +
                    "and distribution as defined by Sections 1 through 9 of this document.",
                "* Redistributions of source code must retain the above copyright " +
                    "notice, this list of conditions and the following disclaimer.\n" +
                    "* Redistributions in binary form must reproduce the above copyright notice.",
            ),
            paragraphs(text),
        )
    }

    /** The notice of ZXing puts its headings between lines of dashes. */
    @Test
    fun `a line of dashes stays apart from the heading next to it`() {
        val dashes = "-".repeat(80)

        assertEquals(
            listOf("$dashes\nNOTICES FOR BARCODE4J\n$dashes", "Barcode4J"),
            paragraphs("$dashes\nNOTICES FOR BARCODE4J\n$dashes\n\nBarcode4J"),
        )
    }

    /** SPEC-010 AC-6, on the file that goes inside the app. */
    @Test
    fun `every license of the app has its text or its terms address`() {
        val licenses = parseLicenses(File("../app/src/main/res/raw/third_party_licenses.txt").readText())
        val withText = licenses.texts.map { it.license }.toSet()

        assertTrue(licenses.components.size > 50, "only ${licenses.components.size} components")
        for (component in licenses.components) {
            assertTrue(component.name.isNotBlank() && component.version.isNotBlank())
            for (license in component.licenses) {
                assertTrue(license in withText || component.termsUrl != null, "${component.name}: $license")
            }
        }
        assertTrue(licenses.texts.all { it.text.length > 500 }, "a license text is too short to be whole")
    }
}
