package com.meshnet.app.roadmap


data class SearchRequest(val requesterId: String, val groupId: String, val queryHash: String, val permissionVerified: Boolean, val maxResults: Int)
object AuthorizedSearch {
    fun allowed(request: SearchRequest): Boolean = RoadmapPrimitives.isIdentifier(request.requesterId,64) && RoadmapPrimitives.isSha256(request.groupId) && RoadmapPrimitives.isSha256(request.queryHash) && request.permissionVerified && request.maxResults in 1..100
}
