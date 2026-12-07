package dev.averyn.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SocialRulesTest {
    @Test
    fun `one button per relation and none for self or blocked`() {
        assertEquals(FollowActions.FOLLOW, FollowActions.forRelation(Relations.NONE))
        assertEquals(FollowActions.CANCEL, FollowActions.forRelation(Relations.REQUESTED))
        assertEquals(FollowActions.UNFOLLOW, FollowActions.forRelation(Relations.FOLLOWING))
        assertNull(FollowActions.forRelation(Relations.SELF))
        assertNull(FollowActions.forRelation(Relations.BLOCKED))
    }

    @Test
    fun `a handle needs the age box and a reserved word is refused`() {
        assertEquals(null, SocialProfile(handle = "ann.b", ageConfirmed = true).problem())
        assertEquals(
            "a handle needs the confirmation of an age of 16 or older",
            SocialProfile(handle = "ann.b").problem(),
        )
        assertEquals("handle is reserved", SocialProfile(handle = "admin", ageConfirmed = true).problem())
    }
}
