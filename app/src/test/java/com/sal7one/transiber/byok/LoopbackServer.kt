package com.sal7one.transiber.byok

import java.net.InetAddress
import okhttp3.mockwebserver.MockWebServer

// Windows can resolve the loopback address to a machine name. Only a literal loopback URL
// qualifies for the HTTP fixture exception in the speech and voice clients.
internal fun MockWebServer.loopbackUrl(path: String) =
    url(path).newBuilder().host(InetAddress.getLoopbackAddress().hostAddress!!).build()
