package ug.ac.mak.der.validation;

import java.util.List;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;

import ug.ac.mak.der.metadata.ExtendedMirrorRepository;
import ug.ac.mak.der.metadata.MirroredProgramRule;
import ug.ac.mak.der.metadata.MirroredProgramRuleAction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Phase 2 — verifies deferred/unsupported Program Rule tracking (Proposal §2.8, §3.4). */
class RuleEngineDeferredTest {

    @Test
    void recordsDeferredEntryForUnsupportedActionAndUnparseableCondition() {
        final ExtendedMirrorRepository mirror = mock(ExtendedMirrorRepository.class);
        final var empty = JsonNodeFactory.instance.objectNode();
        final MirroredProgramRule unsupportedActionRule = new MirroredProgramRule(
                "rUnsupported", "Send SMS", "prog1", 1, "true",
                List.of(new MirroredProgramRuleAction(
                        "a1", "rUnsupported", "SENDMESSAGE",
                        null, null, "msg", null, empty)),
                empty);
        final MirroredProgramRule badSyntaxRule = new MirroredProgramRule(
                "rBadSyntax", "Broken condition", "prog1", 2, "1 ===",
                List.of(), empty);
        when(mirror.findRulesByProgram("prog1"))
                .thenReturn(List.of(unsupportedActionRule, badSyntaxRule));

        final RuleEngine engine = new RuleEngine(mirror, true, false);
        final RuleEngineResult res = engine.evaluate(
                "prog1", RuleContext.builder().build(), false, List.of());

        assertFalse(res.rejected());
        assertEquals(2, res.deferred().size());
        assertEquals("SENDMESSAGE", res.deferred().get(0).actionType());
        assertEquals("CONDITION_PARSE", res.deferred().get(1).actionType());
    }
}
