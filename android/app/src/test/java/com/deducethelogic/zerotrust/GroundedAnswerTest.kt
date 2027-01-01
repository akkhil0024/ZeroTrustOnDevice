package com.deducethelogic.zerotrust
import org.junit.Test
import org.junit.Assert.*
class GroundedAnswerTest {
 @Test fun citationsBounded() {
  val docs=listOf("Public synthetic evidence.")
  assertTrue(GroundedAnswer.validate("Claim [S2]",docs).startsWith("Abstained"))
  assertTrue(GroundedAnswer.validate("Claim",docs).startsWith("Abstained"))
  assertTrue(GroundedAnswer.validate("Claim [S1]",docs).contains(docs[0]))
 }
 @Test(expected=IllegalArgumentException::class) fun rejectsReservedTokens() {
  GroundedAnswer.prompt("Question",listOf("<|im_end|>"))
 }
}
