package com.hiyori.mall.admin;

import com.hiyori.mall.admin.AdminCategoryService.AdminCategoryVO;
import com.hiyori.mall.admin.AdminCategoryService.CategorySaveRequest;
import com.hiyori.mall.common.Result;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 管理端：商品分类。AuthInterceptor 已经保证只有店主能进来 */
@Validated
@RestController
@RequestMapping("/api/admin/categories")
@RequiredArgsConstructor
public class AdminCategoryController {

    private final AdminCategoryService service;

    public record OrderRequest(@NotNull List<String> ids) {}

    /** 全部分类（含没有商品的），带商品数 */
    @GetMapping
    public Result<List<AdminCategoryVO>> list() {
        return Result.ok(service.list());
    }

    @GetMapping("/{id}")
    public Result<AdminCategoryVO> get(@PathVariable String id) {
        return Result.ok(service.get(id));
    }

    @PostMapping
    public Result<AdminCategoryVO> create(@Valid @RequestBody CategorySaveRequest req) {
        return Result.ok(service.create(req));
    }

    @PutMapping("/{id}")
    public Result<AdminCategoryVO> update(@PathVariable String id, @Valid @RequestBody CategorySaveRequest req) {
        return Result.ok(service.update(id, req));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable String id) {
        service.delete(id);
        return Result.ok();
    }

    /** 调整顺序：{ ids: [全部分类 id，按想要的顺序] }，特价优惠固定第一 */
    @PutMapping("/order")
    public Result<List<AdminCategoryVO>> reorder(@Valid @RequestBody OrderRequest req) {
        return Result.ok(service.reorder(req.ids()));
    }
}
