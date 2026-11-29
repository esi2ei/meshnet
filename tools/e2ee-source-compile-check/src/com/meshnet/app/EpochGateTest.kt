package com.meshnet.app

fun main() {
    val session = "session-abc"
    val roster = "a".repeat(64)
    val changedRoster = "b".repeat(64)
    val pending = MeshE2eeEpochGate.pending(session, roster)
    check(!MeshE2eeEpochGate.canSend(pending, roster)) { "pending key distribution must block group sends" }
    check(MeshE2eeEpochGate.canResume(pending, roster)) { "pending epoch should resume for the same roster" }
    check(!MeshE2eeEpochGate.canResume(pending, changedRoster)) { "pending epoch must not resume for a changed roster" }
    val ready = MeshE2eeEpochGate.ready(session, roster)
    check(MeshE2eeEpochGate.canSend(ready, roster)) { "ready epoch should permit sends for the exact roster" }
    check(!MeshE2eeEpochGate.canSend(ready, changedRoster)) { "ready epoch must not send after membership changes" }
    check(MeshE2eeEpochGate.mustRotate(roster, changedRoster)) { "membership change must rotate Megolm epoch" }
    check(!MeshE2eeEpochGate.mustRotate(roster, roster)) { "unchanged membership should not rotate epoch" }
    check(!MeshE2eeEpochGate.canSend("READY:other-session:$roster", changedRoster))
    println("PASS: Megolm epoch gate pending/resume/ready/roster-rotation safety tests")
}
