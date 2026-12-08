package com.themis.engine.domain;

/**
 * Domain exception thrown when a combatant attempts to perform an action
 * whose required {@link ActionType} is not available in the current {@link TurnState}.
 */
public class ActionNotAvailableException extends IllegalStateException {

    private final ActionType actionType;

    public ActionNotAvailableException(ActionType actionType) {
        this(actionType, "Cannot consume action type: " + actionType + " in current turn state");
    }

    public ActionNotAvailableException(ActionType actionType, String message) {
        super(message);
        this.actionType = actionType;
    }

    public ActionType getActionType() {
        return actionType;
    }
}
