package dev.miniapp.assistant.door;

oneway interface IPhoneEvents {
    /** A PhoneEvent. */
    void onEvent(String eventJson);
}
