package dev.miniapp.assistant.door;

import dev.miniapp.assistant.door.IDoorReply;

/**
 * Everything the assistant can do with mini-apps. There is no way here to approve, decline or undo a change.
 * Texts are JSON, see Door.kt.
 */
interface IAssistantDoor {
    /** Door.VERSION of the platform. Never change or remove this method. */
    int version();

    /** A DoorApps. */
    String listApps();

    /** A DoorTools, with only the tools that the person's access choices allow. */
    String listTools(String appId);

    /** Returns at once. The answer goes to the reply. */
    void callTool(String appId, String tool, String argumentsJson, IDoorReply reply);

    /** A DoorDecision about an earlier change, for when the connection was lost in between. */
    String outcome(String ticket);
}
