package com.example.aikb.rag;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroundingVerifierTest {

    private final GroundingVerifier verifier = new GroundingVerifier();

    @Test
    void singleValidCitationIsGrounded() {
        GroundingVerifier.Result result = verifier.verify("准备时间是 8 分钟。【来源：1】", 5);
        assertTrue(result.grounded());
        assertEquals(1, result.citations());
        assertEquals(1, result.distinctSources());
        assertEquals(0, result.invalid());
    }

    @Test
    void multipleCitationsInOneBracket() {
        GroundingVerifier.Result result = verifier.verify("先审批再出行。【来源：1、2】", 5);
        assertTrue(result.grounded());
        assertEquals(2, result.citations());
        assertEquals(2, result.distinctSources());
    }

    @Test
    void halfWidthBracketAndComma() {
        GroundingVerifier.Result result = verifier.verify("见条款 [来源:1,3]", 5);
        assertTrue(result.grounded());
        assertEquals(2, result.distinctSources());
    }

    @Test
    void outOfRangeCitationIsNotGrounded() {
        GroundingVerifier.Result result = verifier.verify("答案在这里。【来源：6】", 5);
        assertFalse(result.grounded());
        assertEquals(1, result.invalid());
        assertEquals("out_of_range", verifier.violationReason(result));
    }

    @Test
    void mixedValidAndInvalidIsNotGrounded() {
        GroundingVerifier.Result result = verifier.verify("甲。【来源：1】乙。【来源：9】", 3);
        assertFalse(result.grounded());
        assertEquals(1, result.distinctSources());
        assertEquals(1, result.invalid());
    }

    @Test
    void answerWithoutCitationIsNotGrounded() {
        GroundingVerifier.Result result = verifier.verify("直接给答案，不做标注。", 5);
        assertFalse(result.grounded());
        assertEquals("no_citation", verifier.violationReason(result));
    }

    @Test
    void reusedCitationOnlyCountsDistinctOnce() {
        GroundingVerifier.Result result = verifier.verify("甲【来源：2】乙【来源：2】", 3);
        assertTrue(result.grounded());
        assertEquals(2, result.citations());
        assertEquals(1, result.distinctSources());
    }

    @Test
    void blankAnswerIsNotGrounded() {
        assertFalse(verifier.verify("  ", 3).grounded());
        assertFalse(verifier.verify(null, 3).grounded());
    }
}
