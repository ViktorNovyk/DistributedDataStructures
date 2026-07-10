package com.example.ds.btree.debug;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/btree")
public class BTreeDebugController {
  private final BTreeDebugService service;

  public BTreeDebugController(BTreeDebugService service) {
    this.service = service;
  }

  @PostMapping("/put")
  public BTreeSnapshot put(@RequestBody PutRequest request) {
    service.put(request.key(), request.value());
    return service.snapshot();
  }

  @GetMapping("/get")
  public ResponseEntity<GetResponse> get(@RequestParam String key) {
    String value = service.get(key);
    if (value == null) {
      return ResponseEntity.ok(new GetResponse(key, false, null));
    }
    return ResponseEntity.ok(new GetResponse(key, true, value));
  }

  @GetMapping("/snapshot")
  public BTreeSnapshot snapshot() {
    return service.snapshot();
  }

  public record PutRequest(String key, String value) {}

  public record GetResponse(String key, boolean found, String value) {}
}
