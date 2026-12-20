package io.github.xmajorsavage.openobd2.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FormulaEvaluatorTest {

    @Test
    fun evaluatesCommonPidFormulas() {
        assertEquals(1726.0, FormulaEvaluator.evaluate("((A * 256) + B) / 4", listOf(0x1A, 0xF8)), 0.0001)
        assertEquals(50.0, FormulaEvaluator.evaluate("A - 40", listOf(0x5A)), 0.0001)
        assertEquals(100.0, FormulaEvaluator.evaluate("A * 100 / 255", listOf(0xFF)), 0.0001)
        assertEquals(12.5, FormulaEvaluator.evaluate("(A * 256 + B) / 1000", listOf(0x30, 0xD4)), 0.0001)
    }

    @Test
    fun handlesPrecedenceUnaryAndFunctions() {
        assertEquals(7.0, FormulaEvaluator.evaluate("1 + 2 * 3", emptyList()), 0.0)
        assertEquals(-5.0, FormulaEvaluator.evaluate("-(A)", listOf(5)), 0.0)
        assertEquals(8.0, FormulaEvaluator.evaluate("2 ^ 3", emptyList()), 0.0)
        assertEquals(-1.0, FormulaEvaluator.evaluate("signed(A)", listOf(0xFF)), 0.0)
        assertEquals(-2.0, FormulaEvaluator.evaluate("signed(A * 256 + B)", listOf(0xFF, 0xFE)), 0.0)
        assertEquals(3.0, FormulaEvaluator.evaluate("max(1, 3, 2)", emptyList()), 0.0)
        assertEquals(4.0, FormulaEvaluator.evaluate("A & 15", listOf(0xF4)), 0.0)
        assertEquals(2.5, FormulaEvaluator.evaluate("a / 2", listOf(5)), 0.0)
    }

    @Test
    fun rejectsUnsafeOrInvalidFormulas() {
        assertNotNull(FormulaEvaluator.validate("System.exit(0)"))
        assertNotNull(FormulaEvaluator.validate("A +"))
        assertNotNull(FormulaEvaluator.validate("(A + B"))
        assertNotNull(FormulaEvaluator.validate("A / 0"))
        assertNotNull(FormulaEvaluator.validate("Runtime.getRuntime()"))
        assertNull(FormulaEvaluator.validate("((A * 256) + B) / 4"))
    }
}
