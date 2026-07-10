package com.example.ds.btree.reclaim;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SnapshotRegistryTest {
  @Test
  void reportsNoActiveReaders() {
    SnapshotRegistry registry = new SnapshotRegistry();

    assertThat(registry.minimumActiveReaderEpoch()).isEqualTo(Long.MAX_VALUE);
  }

  @Test
  void tracksMultipleActiveReadersAndMinimumEpoch() {
    SnapshotRegistry registry = new SnapshotRegistry();

    long first = registry.enter();
    registry.advanceEpoch();
    long second = registry.enter();

    assertThat(registry.minimumActiveReaderEpoch()).isZero();

    registry.exit(first);
    assertThat(registry.minimumActiveReaderEpoch()).isEqualTo(1);

    registry.exit(second);
    assertThat(registry.minimumActiveReaderEpoch()).isEqualTo(Long.MAX_VALUE);
  }

  @Test
  void advancesEpochMonotonically() {
    SnapshotRegistry registry = new SnapshotRegistry();

    assertThat(registry.currentEpoch()).isZero();
    assertThat(registry.advanceEpoch()).isEqualTo(1);
    assertThat(registry.advanceEpoch()).isEqualTo(2);
    assertThat(registry.currentEpoch()).isEqualTo(2);
  }
}
