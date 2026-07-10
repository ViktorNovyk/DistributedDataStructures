package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.ds.btree.page.MMapPageStore;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BTreeSpaceReuseTest {
  @TempDir Path tempDir;

  @Test
  void repeatedOverwritesKeepMMapFileSizeBounded() throws Exception {
    BTreeOptions options = new BTreeOptions(512, ByteOrder.BIG_ENDIAN, 0);
    Path path = tempDir.resolve("space-reuse.db");
    int keyCount = 24;

    try (BTreeStore store = new BTreeStore(new MMapPageStore(path, options), options)) {
      for (int i = 0; i < keyCount; i++) {
        store.put(key(i), value(i));
      }

      long sizeAfterInitialInsert = Files.size(path);

      for (int round = 0; round < 500; round++) {
        store.put(key(round % keyCount), value(round + keyCount));
      }

      long finalSize = Files.size(path);

      assertThat(finalSize % options.pageSize()).isZero();
      assertThat(finalSize).isLessThanOrEqualTo(sizeAfterInitialInsert + 4L * options.pageSize());
      for (int i = 0; i < keyCount; i++) {
        assertThat(store.get(key(i))).isNotNull();
      }
    }
  }

  private static byte[] key(int number) {
    return ("key-%02d".formatted(number)).getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] value(int number) {
    byte[] value = new byte[64];
    Arrays.fill(value, (byte) number);
    return value;
  }
}
