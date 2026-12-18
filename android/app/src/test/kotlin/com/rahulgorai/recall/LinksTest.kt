package com.rahulgorai.recall

import com.rahulgorai.recall.data.findLink
import com.rahulgorai.recall.data.sourceOf
import com.rahulgorai.recall.data.tooLong
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinksTest {
  @Test fun findsLinkInsideSharedText() {
    assertEquals("https://youtu.be/abc?si=1", findLink("Watch \"Title\" https://youtu.be/abc?si=1"))
    assertEquals("https://fb.watch/x/", findLink("See this (https://fb.watch/x/)."))
    assertNull(findLink("no link here"))
    assertNull(findLink(null))
  }

  @Test fun recognisesSitesButNotLookalikes() {
    assertEquals("instagram", sourceOf("https://www.instagram.com/reel/A/"))
    assertEquals("facebook", sourceOf("https://m.facebook.com/reel/1"))
    assertEquals("youtube", sourceOf("https://youtu.be/a"))
    assertEquals("web", sourceOf("https://notinstagram.com/reel/A"))
  }

  @Test fun twoMinutesThirtyIsTheLimit() {
    listOf(0.0, 149.0, 150.0, 150.4).forEach { assertFalse("$it s", tooLong(it)) }
    listOf(150.6, 151.0, 600.0).forEach { assertTrue("$it s", tooLong(it)) }
  }
}
