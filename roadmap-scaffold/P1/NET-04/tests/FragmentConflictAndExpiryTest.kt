package com.meshnet.app.roadmap


import org.junit.Assert.*
import org.junit.Test
class FragmentConflictAndExpiryTest { @Test fun conflictingDuplicateFragmentIsRejected() { val a=FragmentRecord("p",1,2,"a",100); val b=a.copy(payloadHash="b"); assertFalse(FragmentAssemblyPolicy.acceptDuplicate(a,b)) } }
