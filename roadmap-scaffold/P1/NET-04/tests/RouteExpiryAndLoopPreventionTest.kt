package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class RouteExpiryAndLoopPreventionTest { @Test fun repeatedHopAndExpiredRouteAreRejected() { assertFalse(RouteSafety.accept(listOf("a","b","a"), 100, 99)); assertFalse(RouteSafety.accept(listOf("a","b"), 100, 100)) } }
