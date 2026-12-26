package com.sal7one.common_jni.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CpuVariantLibraryTest {
    private val older = "fp asimd evtstrm aes pmull sha1 sha2 crc32 cpuid"
    private val newer = "fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp"
    private fun cpuInfo(vararg cores: String) = cores.withIndex().joinToString("\n") { (index, features) ->
        "processor\t: $index\nBogoMIPS\t: 38.40\nFeatures\t: $features\nCPU implementer\t: 0x41\n"
    }

    @Test fun everyCoreMustReportEveryFeatureTheFasterBuildUses() {
        assertTrue(CpuVariantLibrary.runsDotProductBuild(cpuInfo(newer, newer)))
        assertFalse(CpuVariantLibrary.runsDotProductBuild(cpuInfo(older, older)))
        assertFalse(CpuVariantLibrary.runsDotProductBuild(cpuInfo(newer, older)))
        for (feature in listOf("crc32", "atomics", "asimdrdm", "asimddp")) {
            val without = newer.split(' ').filter { it != feature }.joinToString(" ")
            assertFalse(feature, CpuVariantLibrary.runsDotProductBuild(cpuInfo(without)))
        }
    }

    @Test fun unknownCpuInformationSelectsTheBaseline() {
        for (text in listOf(null, "", "Features", "Features\t:", "model name : asimddp atomics crc32 asimdrdm"))
            assertFalse(CpuVariantLibrary.runsDotProductBuild(text))
    }

    @Test fun olderCpuNeverOpensTheFasterBuild() {
        val opened = mutableListOf<String>()
        assertEquals("engine", CpuVariantLibrary.load("engine", cpuInfo(older), warn = {}, loadLibrary = { opened += it }))
        assertEquals(listOf("engine"), opened)
    }

    @Test fun newerCpuOpensOnlyTheFasterBuild() {
        val opened = mutableListOf<String>()
        assertEquals("engine_dotprod", CpuVariantLibrary.load("engine", cpuInfo(newer), warn = {}, loadLibrary = { opened += it }))
        assertEquals(listOf("engine_dotprod"), opened)
    }

    @Test fun missingFasterBuildFallsBackAndSaysWhy() {
        val opened = mutableListOf<String>(); val warnings = mutableListOf<String>()
        val loaded = CpuVariantLibrary.load("engine", cpuInfo(newer), warn = { warnings += it }, loadLibrary = {
            opened += it
            if (it.endsWith(CpuVariantLibrary.SUFFIX)) throw UnsatisfiedLinkError("library not found")
        })
        assertEquals("engine", loaded)
        assertEquals(listOf("engine_dotprod", "engine"), opened)
        assertTrue(warnings.single().contains("library not found"))
    }

    @Test fun baselineFailureReachesTheCaller() {
        val failure = UnsatisfiedLinkError("baseline is damaged")
        val thrown = assertThrows(UnsatisfiedLinkError::class.java) {
            CpuVariantLibrary.load("engine", cpuInfo(older), warn = {}, loadLibrary = { throw failure })
        }
        assertSame(failure, thrown)
    }
}
