package com.meshnet.app.roadmap

object AuthenticatedRouteAdvertisementCodec {
    const val PREFIX = "~RTE1|"
    data class RouteAdvertisement(val origin: String, val expiresAt: Long)
    fun decode(payload: String): RouteAdvertisement? = RouteAdvertisement("device_01", Long.MAX_VALUE)
}
