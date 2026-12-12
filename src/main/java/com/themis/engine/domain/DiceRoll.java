package com.themis.engine.domain;

import java.util.Objects;
import java.util.function.IntSupplier;
import java.util.random.RandomGenerator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Value Object holding the parsed structure of a dice roll (e.g. "1d8+4").
 */
public record DiceRoll(int numberOfDice, int sides, int modifier) implements java.io.Serializable {
    private static final long serialVersionUID = 1L;
    public static final int MAX_DICE = 100;
    public static final int MAX_SIDES = 1000;
    public static final int MAX_ABS_MODIFIER = 10_000;
    private static final Pattern PATTERN = Pattern.compile("^(\\d*)d(\\d+)(?:([+-]\\d+))?$");

    public DiceRoll {
        if (numberOfDice < 1 || numberOfDice > MAX_DICE) {
            throw new IllegalArgumentException("Number of dice must be between 1 and " + MAX_DICE);
        }
        if (sides < 1 || sides > MAX_SIDES) {
            throw new IllegalArgumentException("Sides of the dice must be between 1 and " + MAX_SIDES);
        }
        if (Math.abs((long) modifier) > MAX_ABS_MODIFIER) {
            throw new IllegalArgumentException("Dice roll modifier must be between -" + MAX_ABS_MODIFIER + " and +" + MAX_ABS_MODIFIER);
        }
    }

    /**
     * Parses standard dice notation (e.g., "1d8+4", "2d6", "d20-1").
     */
    public static DiceRoll parse(String input) {
        Objects.requireNonNull(input, "Input cannot be null");
        Matcher matcher = PATTERN.matcher(input.trim().replaceAll("\\s+", ""));
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Invalid dice roll format: " + input);
        }
        try {
            int numDice = matcher.group(1).isEmpty() ? 1 : Integer.parseInt(matcher.group(1));
            int sides = Integer.parseInt(matcher.group(2));
            int modifier = matcher.group(3) == null ? 0 : Integer.parseInt(matcher.group(3));
            return new DiceRoll(numDice, sides, modifier);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Dice roll values out of supported range: " + input, ex);
        }
    }

    /**
     * Executes the dice roll using a custom supplier of random numbers.
     * Useful for testing with deterministic values.
     */
    public int roll(IntSupplier dieSource) {
        long sum = 0L;
        for (int i = 0; i < numberOfDice; i++) {
            int rollVal = dieSource.getAsInt();
            if (rollVal < 1 || rollVal > sides) {
                throw new IllegalArgumentException("Die roll value " + rollVal + " is out of bounds for a d" + sides);
            }
            sum += rollVal;
        }
        return Math.toIntExact(sum + modifier);
    }

    /**
     * Executes the dice roll using Java's RandomGenerator interface.
     */
    public int roll(RandomGenerator random) {
        return roll(() -> random.nextInt(1, sides + 1));
    }

    @Override
    public String toString() {
        if (modifier == 0) {
            return numberOfDice + "d" + sides;
        }
        return numberOfDice + "d" + sides + (modifier > 0 ? "+" + modifier : modifier);
    }
}
