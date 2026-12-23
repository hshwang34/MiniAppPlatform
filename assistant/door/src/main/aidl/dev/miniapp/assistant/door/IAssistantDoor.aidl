package dev.miniapp.assistant.door;

import dev.miniapp.assistant.door.IDoorReply;

/**
 * Everything the assistant can do with mini-apps. Changes are saved at once, and the platform tells the person.
 * Texts are JSON, see Door.kt.
 */
interface IAssistantDoor {
    /** Door.VERSION of the platform. Never change or remove this method. */
    int version();

    /** A DoorApps. */
    String listApps();

    /** A DoorTools, with only the tools that the person's access choices allow. */
    String listTools(String appId);

    /**
     * Returns at once. The answer goes to the reply.
     *
     * @param requestId the same for all calls that belong to one request of the person. They are undone together.
     */
    void callTool(String requestId, String appId, String tool, String argumentsJson, IDoorReply reply);

    /**
     * Undoes the assistant's newest request that is not undone, whole or not at all. Once for each request of
     * the person. The answer goes to the reply.
     */
    void undoLast(String requestId, IDoorReply reply);

    /**
     * The person tapped Undo on the assistant's notice for this request. The same rules as for undoLast, and nothing
     * is undone if another request is the newest by now. The answer goes to the reply.
     */
    void undoShown(String requestId, IDoorReply reply);
}
