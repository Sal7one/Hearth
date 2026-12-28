package com.sal7one.common_jni

import org.junit.Assume.assumeNoException
import java.io.File
import java.nio.file.FileSystemException
import java.nio.file.Files

internal fun createTestSymlink(link: File, target: File) {
    try {
        Files.createSymbolicLink(link.toPath(), target.toPath())
    } catch (failure: FileSystemException) {
        // The Windows JDK exposes ERROR_PRIVILEGE_NOT_HELD (1314) only as a reason string.
        if (File.separatorChar != '\\' || failure.reason?.trimEnd('.') != "A required privilege is not held by the client") {
            throw failure
        }
        assumeNoException("Windows denied permission to create the test symlink", failure)
    }
}
