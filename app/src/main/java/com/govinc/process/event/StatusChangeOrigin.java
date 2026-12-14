package com.govinc.process.event;

/** Where a status change came from; lets the process engine ignore changes caused by its own runs. */
public enum StatusChangeOrigin {
    UI,
    DIRECT,
    PROCESS,
    API
}
