package com.hiyori.mall.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.hiyori.mall.catalog.entity.Banner;
import com.hiyori.mall.catalog.entity.Category;
import com.hiyori.mall.catalog.entity.HomeSection;
import com.hiyori.mall.catalog.mapper.BannerMapper;
import com.hiyori.mall.catalog.mapper.CategoryMapper;
import com.hiyori.mall.catalog.mapper.HomeSectionMapper;
import com.hiyori.mall.catalog.mapper.ProductMapper;
import com.hiyori.mall.catalog.service.CatalogService;
import com.hiyori.mall.common.BizException;
import com.hiyori.mall.common.ErrorCode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 分类管理：新增 / 改名改图标 / 调顺序 / 删除。
 * - deals（特价优惠）是自动分类：可以改名字和图标，不能删，永远排第一。
 * - 删除：分类下还有商品（含已下架）就不让删，免得商品没地方去；首页轮播 / 区块跳到它的，改成不跳。
 * - 新分类的编码（id）自动生成：英文名转小写字母，重复或没英文名就用 cat1、cat2……
 * 任何改动都清首页和分类缓存。
 */
@Service
@RequiredArgsConstructor
public class AdminCategoryService {

    private final CategoryMapper categoryMapper;
    private final ProductMapper productMapper;
    private final BannerMapper bannerMapper;
    private final HomeSectionMapper homeSectionMapper;

    public record CategorySaveRequest(
            @NotBlank @Size(max = 32) String name,
            @Size(max = 64) String nameEn,
            @Size(max = 16) String emoji,
            @Size(max = 64) String desc,
            @Size(max = 128) String descEn) {}

    /** total = 全部商品数（含已下架），onShelf = 上架数；auto = 特价这种自动分类 */
    public record AdminCategoryVO(
            String id, String name, String nameEn, String emoji, String desc, String descEn,
            int sort, long total, long onShelf, boolean auto) {}

    public List<AdminCategoryVO> list() {
        Map<String, Long> all = new HashMap<>();
        productMapper.countAllByCategory().forEach(c -> all.put(c.getCategoryId(), c.getTotal()));
        Map<String, Long> shelf = new HashMap<>();
        productMapper.countOnShelfByCategory().forEach(c -> shelf.put(c.getCategoryId(), c.getTotal()));
        long deals = productMapper.countDeals();
        return sorted().stream().map(c -> {
            boolean auto = isDeals(c.getId());
            return new AdminCategoryVO(c.getId(), c.getName(), c.getNameEn(), c.getEmoji(),
                    c.getDescription(), c.getDescriptionEn(), c.getSort() == null ? 0 : c.getSort(),
                    auto ? deals : all.getOrDefault(c.getId(), 0L),
                    auto ? deals : shelf.getOrDefault(c.getId(), 0L), auto);
        }).toList();
    }

    public AdminCategoryVO get(String id) {
        require(id);
        return list().stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    /** 新建的排在最后（可以再调顺序） */
    @Transactional
    @CacheEvict(cacheNames = {CatalogService.CACHE_HOME, CatalogService.CACHE_CATEGORIES}, allEntries = true)
    public AdminCategoryVO create(CategorySaveRequest req) {
        Category c = new Category();
        c.setId(newId(req.nameEn()));
        apply(c, req);
        c.setImage("");
        int max = sorted().stream().mapToInt(x -> x.getSort() == null ? 0 : x.getSort()).max().orElse(0);
        c.setSort(max + 1);
        categoryMapper.insert(c);
        return get(c.getId());
    }

    @Transactional
    @CacheEvict(cacheNames = {CatalogService.CACHE_HOME, CatalogService.CACHE_CATEGORIES}, allEntries = true)
    public AdminCategoryVO update(String id, CategorySaveRequest req) {
        Category c = require(id);
        apply(c, req);
        categoryMapper.updateById(c);
        return get(id);
    }

    /** 传入全部分类 id 的新顺序；特价优惠不管传在哪，都固定排第一 */
    @Transactional
    @CacheEvict(cacheNames = {CatalogService.CACHE_HOME, CatalogService.CACHE_CATEGORIES}, allEntries = true)
    public List<AdminCategoryVO> reorder(List<String> ids) {
        Set<String> existing = new HashSet<>();
        sorted().forEach(c -> existing.add(c.getId()));
        if (ids == null || ids.size() != existing.size() || !existing.equals(new HashSet<>(ids))) {
            throw new BizException(ErrorCode.BAD_REQUEST, "分类列表已经变了，请刷新后再排");
        }
        List<String> order = new ArrayList<>();
        if (existing.contains(CatalogService.CAT_DEALS)) order.add(CatalogService.CAT_DEALS);
        ids.stream().filter(id -> !isDeals(id)).forEach(order::add);
        for (int i = 0; i < order.size(); i++) {
            Category c = new Category();
            c.setId(order.get(i));
            c.setSort(i);
            categoryMapper.updateById(c);
        }
        return list();
    }

    @Transactional
    @CacheEvict(cacheNames = {CatalogService.CACHE_HOME, CatalogService.CACHE_CATEGORIES}, allEntries = true)
    public void delete(String id) {
        require(id);
        if (isDeals(id)) {
            throw new BizException(ErrorCode.BAD_REQUEST, "「特价优惠」是自动分类，不能删除");
        }
        long n = productMapper.countAllByCategory().stream()
                .filter(c -> id.equals(c.getCategoryId())).mapToLong(ProductMapper.CategoryCount::getTotal).sum();
        if (n > 0) {
            throw new BizException(ErrorCode.BAD_REQUEST,
                    "这个分类下还有 " + n + " 件商品（含已下架），先把它们改到别的分类再删");
        }
        bannerMapper.update(null, new LambdaUpdateWrapper<Banner>()
                .eq(Banner::getLinkCategoryId, id).set(Banner::getLinkCategoryId, ""));
        homeSectionMapper.update(null, new LambdaUpdateWrapper<HomeSection>()
                .eq(HomeSection::getLinkCategoryId, id).set(HomeSection::getLinkCategoryId, ""));
        categoryMapper.deleteById(id);
    }

    /* ---------- 工具 ---------- */

    private List<Category> sorted() {
        return categoryMapper.selectList(new LambdaQueryWrapper<Category>()
                .orderByAsc(Category::getSort).orderByAsc(Category::getId));
    }

    private Category require(String id) {
        Category c = StringUtils.hasText(id) ? categoryMapper.selectById(id) : null;
        if (c == null) throw new BizException(ErrorCode.NOT_FOUND, "分类不存在");
        return c;
    }

    private static boolean isDeals(String id) {
        return CatalogService.CAT_DEALS.equals(id);
    }

    /** 英文名 → 小写字母数字编码（如 Korean Food → koreanfood）；空或重复就用 cat1、cat2…… */
    private String newId(String nameEn) {
        String base = nameEn == null ? "" : nameEn.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if (base.length() > 24) base = base.substring(0, 24);
        if (!base.isEmpty() && !isDeals(base) && !"order".equals(base) && categoryMapper.selectById(base) == null) return base;
        for (int i = 1; ; i++) {
            String id = (base.isEmpty() ? "cat" : base) + i;
            if (id.length() <= 32 && categoryMapper.selectById(id) == null) return id;
        }
    }

    private static void apply(Category c, CategorySaveRequest req) {
        c.setName(req.name().trim());
        c.setNameEn(trim(req.nameEn()));
        c.setEmoji(trim(req.emoji()).isEmpty() ? "📦" : trim(req.emoji()));
        c.setDescription(trim(req.desc()));
        c.setDescriptionEn(trim(req.descEn()));
    }

    private static String trim(String s) {
        return StringUtils.hasText(s) ? s.trim() : "";
    }
}
