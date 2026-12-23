package dev.miniapp.assistant.door;

oneway interface IDoorReply {
    /** A DoorResult. */
    void onResult(String resultJson);

    /** A DoorDecision. Only after a result that was waiting. */
    void onDecision(String decisionJson);
}
