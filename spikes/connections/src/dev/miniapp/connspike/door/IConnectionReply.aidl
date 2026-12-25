package dev.miniapp.connspike.door;

oneway interface IConnectionReply {
    /** {"status":"ok","data":{...}} or {"status":"offline"|"failed"} */
    void onReply(String requestId, String reply);
}
