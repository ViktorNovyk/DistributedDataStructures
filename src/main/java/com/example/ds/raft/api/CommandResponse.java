package com.example.ds.raft.api;

/** A command acknowledged only after commitment and ordered application. */
public record CommandResponse(long index, long term, String command, boolean committed, boolean applied) {
}
