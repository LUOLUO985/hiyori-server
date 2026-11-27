package com.hiyori.mall.admin;

import com.hiyori.mall.admin.AdminBannerService.AdminBannerVO;
import com.hiyori.mall.admin.AdminBannerService.BannerSaveRequest;
import com.hiyori.mall.common.Result;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 管理端：首页轮播图。AuthInterceptor 已经保证只有店主能进来 */
@Validated
@RestController
@RequestMapping("/api/admin/banners")
@RequiredArgsConstructor
public class AdminBannerController {

    private final AdminBannerService service;

    public record EnabledRequest(@Min(0) @Max(1) int enabled) {}

    public record OrderRequest(@NotNull List<Long> ids) {}

    @GetMapping
    public Result<List<AdminBannerVO>> list() {
        return Result.ok(service.list());
    }

    @GetMapping("/{id}")
    public Result<AdminBannerVO> get(@PathVariable long id) {
        return Result.ok(service.get(id));
    }

    @PostMapping
    public Result<AdminBannerVO> create(@Valid @RequestBody BannerSaveRequest req) {
        return Result.ok(service.create(req));
    }

    @PutMapping("/{id}")
    public Result<AdminBannerVO> update(@PathVariable long id, @Valid @RequestBody BannerSaveRequest req) {
        return Result.ok(service.update(id, req));
    }

    /** 显示 1 / 隐藏 0 */
    @PatchMapping("/{id}/enabled")
    public Result<Void> setEnabled(@PathVariable long id, @Valid @RequestBody EnabledRequest req) {
        service.setEnabled(id, req.enabled());
        return Result.ok();
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable long id) {
        service.delete(id);
        return Result.ok();
    }

    /** 调整顺序：{ ids: [全部轮播图 id，按想要的顺序] } */
    @PutMapping("/order")
    public Result<List<AdminBannerVO>> reorder(@Valid @RequestBody OrderRequest req) {
        return Result.ok(service.reorder(req.ids()));
    }
}
