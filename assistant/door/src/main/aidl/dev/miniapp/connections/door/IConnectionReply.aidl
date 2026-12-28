package dev.miniapp.connections.door;

oneway interface IConnectionReply {
    /** {"status":"ok","data":{...}} or {"status":"offline"|"failed"|"limited","retryAfterSeconds":60} */
    void onReply(String reply);
}
