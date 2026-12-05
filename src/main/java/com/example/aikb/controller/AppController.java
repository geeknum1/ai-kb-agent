package com.example.aikb.controller;

import com.example.aikb.common.Result;
import com.example.aikb.model.dto.ApiKeyVO;
import com.example.aikb.model.dto.AppRequest;
import com.example.aikb.model.dto.AppStatusRequest;
import com.example.aikb.model.dto.AppVO;
import com.example.aikb.model.dto.AppVersionVO;
import com.example.aikb.service.AppConfigService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/apps")
@RequiredArgsConstructor
public class AppController {

    private final AppConfigService appConfigService;

    @GetMapping
    public Result<List<AppVO>> list(
            @RequestParam(value = "includeDisabled", defaultValue = "false") boolean includeDisabled) {
        return Result.ok(appConfigService.list(includeDisabled));
    }

    @GetMapping("/{id}")
    public Result<AppVO> get(@PathVariable("id") Long id) {
        return Result.ok(appConfigService.get(id));
    }

    @PostMapping
    public Result<AppVO> create(@Valid @RequestBody AppRequest request) {
        return Result.ok(appConfigService.create(request));
    }

    @PutMapping("/{id}")
    public Result<AppVO> update(@PathVariable("id") Long id, @Valid @RequestBody AppRequest request) {
        return Result.ok(appConfigService.update(id, request));
    }

    @PutMapping("/{id}/status")
    public Result<AppVO> updateStatus(@PathVariable("id") Long id,
                                      @Valid @RequestBody AppStatusRequest request) {
        return Result.ok(appConfigService.updateStatus(id, request.enabled()));
    }

    @GetMapping("/{id}/versions")
    public Result<List<AppVersionVO>> versions(@PathVariable("id") Long id) {
        return Result.ok(appConfigService.listVersions(id));
    }

    @PostMapping("/{id}/rotate-key")
    public Result<ApiKeyVO> rotateKey(@PathVariable("id") Long id) {
        return Result.ok(appConfigService.rotateApiKey(id));
    }

    @PostMapping("/{id}/versions/{version}/restore")
    public Result<AppVO> restoreVersion(@PathVariable("id") Long id,
                                        @PathVariable("version") Integer version) {
        return Result.ok(appConfigService.restoreVersion(id, version));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        appConfigService.delete(id);
        return Result.ok();
    }
}
