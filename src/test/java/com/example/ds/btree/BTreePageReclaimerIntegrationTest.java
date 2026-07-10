package com.example.ds.btree;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.ds.btree.page.InMemoryPageStore;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class BTreePageReclaimerIntegrationTest {
  @Test
  void repeatedOverwritesReuseRetiredPages() {
    BTreeOptions options = new BTreeOptions(256, ByteOrder.BIG_ENDIAN, 0);
    try (InMemoryPageStore pageStore = new InMemoryPageStore(options);
        BTreeStore store = new BTreeStore(pageStore, options)) {
      store.put(bytes("key"), bytes("v1"));
      long pageCountAfterFirstPut = pageStore.readHeader().filePageCount();

      store.put(bytes("key"), bytes("v2"));
      store.put(bytes("key"), bytes("v3"));
      store.put(bytes("key"), bytes("v4"));

      assertThat(store.get(bytes("key"))).isEqualTo(bytes("v4"));
      assertThat(pageStore.readHeader().filePageCount()).isEqualTo(pageCountAfterFirstPut);
    }
  }

  private static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }
}
