package com.prism.gateway.admin;

import com.prism.gateway.keys.KeyService;
import com.prism.gateway.keys.KeyService.CreatedKey;
import com.prism.gateway.keys.KeyService.KeyRequest;
import com.prism.gateway.keys.KeyView;
import com.prism.gateway.logstore.Views;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Key lifecycle: create (key returned once), edit, rotate, disable/enable, reset monthly usage. */
@RestController
@RequestMapping("/admin/keys")
public class KeysController {
  private final KeyService keys;

  public KeysController(KeyService keys) {
    this.keys = keys;
  }

  @GetMapping
  public Views.Items<KeyView> list() {
    return new Views.Items<>(keys.list());
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public CreatedKey create(@RequestBody KeyRequest req) {
    return keys.create(req);
  }

  @PatchMapping("/{id}")
  public KeyView update(@PathVariable UUID id, @RequestBody KeyRequest req) {
    return keys.update(id, req);
  }

  @PostMapping("/{id}/rotate")
  public CreatedKey rotate(@PathVariable UUID id) {
    return keys.rotate(id);
  }

  @PostMapping("/{id}/disable")
  public KeyView disable(@PathVariable UUID id) {
    return keys.setStatus(id, false);
  }

  @PostMapping("/{id}/enable")
  public KeyView enable(@PathVariable UUID id) {
    return keys.setStatus(id, true);
  }

  @PostMapping("/{id}/reset-usage")
  public KeyView resetUsage(@PathVariable UUID id) {
    return keys.resetUsage(id);
  }
}
