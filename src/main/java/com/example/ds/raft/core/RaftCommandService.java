package com.example.ds.raft.core;

/** Client command submission surface. */
public interface RaftCommandService {

    CommandSubmission submitCommand(String command);
}
