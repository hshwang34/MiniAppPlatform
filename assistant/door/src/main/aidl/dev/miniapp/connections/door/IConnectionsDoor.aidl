package dev.miniapp.connections.door;

import dev.miniapp.connections.door.IConnectionReply;

/**
 * What the platform asks of the online part, which has the internet: one listed service, or one web address the
 * person approved. This is the only call from the platform to the online part. Texts are JSON, see ConnectionsDoor.kt.
 */
interface IConnectionsDoor {
    /** request is {"block","operation","params"}. Exactly one reply. */
    oneway void call(String requestId, String request, IConnectionReply reply);
    /** request is {"url","addresses"}. The online part checks the address again. */
    oneway void get(String requestId, String request, IConnectionReply reply);
    oneway void cancel(String requestId);
}
