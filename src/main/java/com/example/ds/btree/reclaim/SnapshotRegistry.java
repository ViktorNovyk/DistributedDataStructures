package com.example.ds.btree.reclaim;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class SnapshotRegistry {
  private final AtomicLong currentEpoch = new AtomicLong();
  private final AtomicLong nextReaderId = new AtomicLong();
  private final ConcurrentHashMap<Long, Long> activeReaders = new ConcurrentHashMap<>();

  public long enter() {
    long readerId = nextReaderId.incrementAndGet();
    long epoch = currentEpoch.get();
    activeReaders.put(readerId, epoch);
    return readerId;
  }

  public void exit(long readerId) {
    activeReaders.remove(readerId);
  }

  public long currentEpoch() {
    return currentEpoch.get();
  }

  public long advanceEpoch() {
    return currentEpoch.incrementAndGet();
  }

  public long minimumActiveReaderEpoch() {
    return activeReaders.values().stream().mapToLong(Long::longValue).min().orElse(Long.MAX_VALUE);
  }
}
