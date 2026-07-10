package com.example.ds.btree;

import java.nio.charset.StandardCharsets;

final class BTreeLog {
  private BTreeLog() {}

  static String key(byte[] key) {
    return "\"" + new String(key, StandardCharsets.UTF_8) + "\"";
  }
}
