package de.officecompanion.dialog;

/** Zustände der DialogStateMachine (Logik folgt ab Schritt 2). */
public enum DialogState {
    IDLE,
    GREETING,
    CONVERSATION,
    ENROLLMENT,
    FORGET
}
