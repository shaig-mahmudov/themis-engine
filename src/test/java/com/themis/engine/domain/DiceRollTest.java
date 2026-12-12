package com.themis.engine.domain;

import org.junit.jupiter.api.Test;
import java.util.random.RandomGenerator;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DiceRollTest {

    @Test
    void testParsing() {
        var roll1 = DiceRoll.parse("1d8+4");
        assertEquals(1, roll1.numberOfDice());
        assertEquals(8, roll1.sides());
        assertEquals(4, roll1.modifier());
        assertEquals("1d8+4", roll1.toString());

        var roll2 = DiceRoll.parse("2d6");
        assertEquals(2, roll2.numberOfDice());
        assertEquals(6, roll2.sides());
        assertEquals(0, roll2.modifier());
        assertEquals("2d6", roll2.toString());

        var roll3 = DiceRoll.parse("d20-1");
        assertEquals(1, roll3.numberOfDice());
        assertEquals(20, roll3.sides());
        assertEquals(-1, roll3.modifier());
        assertEquals("1d20-1", roll3.toString());
    }

    @Test
    void testInvalidParsing() {
        assertThrows(IllegalArgumentException.class, () -> DiceRoll.parse("invalid"));
        assertThrows(IllegalArgumentException.class, () -> DiceRoll.parse("1d"));
        assertThrows(IllegalArgumentException.class, () -> DiceRoll.parse("d"));
    }

    @Test
    void testRollWithIntSupplier() {
        var roll = new DiceRoll(2, 6, 3); // 2d6+3
        int result = roll.roll(() -> 4);
        assertEquals(4 + 4 + 3, result);
    }

    @Test
    void testRollWithRandomGenerator() {
        var roll = new DiceRoll(1, 8, 2);
        var mockRng = mock(RandomGenerator.class);
        when(mockRng.nextInt(1, 9)).thenReturn(5);

        int result = roll.roll(mockRng);
        assertEquals(5 + 2, result);
        verify(mockRng).nextInt(1, 9);
    }

    @Test
    void testDiceRollEnforcesUpperAndLowerBounds() {
        // Boundary valid values
        assertDoesNotThrow(() -> new DiceRoll(DiceRoll.MAX_DICE, DiceRoll.MAX_SIDES, DiceRoll.MAX_ABS_MODIFIER));
        assertDoesNotThrow(() -> new DiceRoll(1, 6, -DiceRoll.MAX_ABS_MODIFIER));

        // Exceeding bounds rejected
        assertThrows(IllegalArgumentException.class, () -> new DiceRoll(DiceRoll.MAX_DICE + 1, 6, 0));
        assertThrows(IllegalArgumentException.class, () -> new DiceRoll(1, DiceRoll.MAX_SIDES + 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new DiceRoll(1, 6, DiceRoll.MAX_ABS_MODIFIER + 1));
        assertThrows(IllegalArgumentException.class, () -> new DiceRoll(1, 6, -DiceRoll.MAX_ABS_MODIFIER - 1));
        assertThrows(IllegalArgumentException.class, () -> new DiceRoll(1, 6, Integer.MIN_VALUE));

        // Parsing oversized integers or out-of-range dice rejected cleanly
        assertThrows(IllegalArgumentException.class, () -> DiceRoll.parse("999999999999d6"));
        assertThrows(IllegalArgumentException.class, () -> DiceRoll.parse("101d6"));
        assertThrows(IllegalArgumentException.class, () -> DiceRoll.parse("1d1001"));
        assertThrows(IllegalArgumentException.class, () -> DiceRoll.parse("1d6+10001"));
    }
}
