package com.example.ds.btree;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import org.junit.jupiter.api.Test;

class BTreePackageBaselineTest {
  @Test
  void packageIsReadyForFocusedTests() {
    assertDoesNotThrow(BTreeOptions::defaults);
  }
}
