package dev.miniapp.assistant.door;

oneway interface IDoorReply {
    /** A DoorResult. */
    void onResult(String resultJson);
}
