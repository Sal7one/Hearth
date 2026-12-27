package com.sal7one.transiber.setup

import android.content.Context
import java.nio.file.FileSystems
import java.security.SecureRandom

/** Robolectric on Windows has neither AndroidKeyStore nor Android's POSIX file mode support.
 * Exercise the SDK's existing-key path with an ephemeral file in the test application's sandbox.
 * Hosts with POSIX support exercise actual key creation.
 */
internal fun prepareTvSpeechCredentialFixture(context: Context) {
    if ("posix" in FileSystems.getDefault().supportedFileAttributeViews()) return
    val file = context.filesDir.resolve("byok_basic.key")
    if (!file.exists()) file.writeBytes(ByteArray(32).also { SecureRandom().nextBytes(it) })
}
