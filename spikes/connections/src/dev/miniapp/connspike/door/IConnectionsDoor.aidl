package dev.miniapp.connspike.door;

import dev.miniapp.connspike.door.IConnectionReply;

/** The door of brief 015, as a throwaway. The platform calls the online part through it. */
interface IConnectionsDoor {
    int version();
    /** request is {"connection","operation","params"}. Exactly one reply. */
    oneway void call(String requestId, String request, IConnectionReply reply);
    oneway void cancel(String requestId);
}
