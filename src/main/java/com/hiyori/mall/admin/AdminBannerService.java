package com.hiyori.mall.admin;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.hiyori.mall.catalog.entity.Banner;
import com.hiyori.mall.catalog.mapper.BannerMapper;
import com.hiyori.mall.catalog.mapper.CategoryMapper;
import com.hiyori.mall.catalog.service.CatalogService;
import com.hiyori.mall.common.BizException;
import com.hiyori.mall.common.ErrorCode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 首页轮播图（介绍图 / 特惠图）。一张可以是图片，也可以是纯文字（没图时首页显示彩色文字卡片）；
 * 有图又填了标题，首页会把标题叠在图片下方。link = 点了跳到哪个分类（含 deals 特价优惠），空 = 不跳。
 * 任何改动都清首页缓存，顾客下次刷新就能看到。
 */
@Service
@RequiredArgsConstructor
public class AdminBannerService {

    private final BannerMapper bannerMapper;
    private final CategoryMapper categoryMapper;

    public record BannerSaveRequest(
            @Size(max = 64) String title,
            @Size(max = 96) String titleEn,
            @Size(max = 128) String sub,
            @Size(max = 160) String subEn,
            @Size(max = 512) String image,
            @Size(max = 32) String link,
            @Min(0) @Max(1) Integer enabled) {}

    public record AdminBannerVO(
            long id, String title, String titleEn, String sub, String subEn,
            String image, String link, int sort, int enabled) {
        static AdminBannerVO of(Banner b) {
            return new AdminBannerVO(b.getId(), b.getTitle(), b.getTitleEn(), b.getSub(), b.getSubEn(),
                    b.getImage(), b.getLinkCategoryId(), b.getSort(), b.getEnabled());
        }
    }

    /** 全部轮播图（含已隐藏），按首页显示顺序 */
    public List<AdminBannerVO> list() {
        return bannerMapper.selectList(new LambdaQueryWrapper<Banner>()
                        .orderByAsc(Banner::getSort).orderByAsc(Banner::getId))
                .stream().map(AdminBannerVO::of).toList();
    }

    public AdminBannerVO get(long id) {
        return AdminBannerVO.of(require(id));
    }

    /** 新建的排在最后 */
    @Transactional
    @CacheEvict(cacheNames = CatalogService.CACHE_HOME, allEntries = true)
    public AdminBannerVO create(BannerSaveRequest req) {
        Banner b = new Banner();
        apply(b, req);
        if (b.getEnabled() == null) b.setEnabled(1);
        Banner last = bannerMapper.selectOne(new LambdaQueryWrapper<Banner>()
                .orderByDesc(Banner::getSort).last("LIMIT 1"));
        b.setSort(last == null ? 0 : last.getSort() + 1);
        bannerMapper.insert(b);
        return AdminBannerVO.of(b);
    }

    @Transactional
    @CacheEvict(cacheNames = CatalogService.CACHE_HOME, allEntries = true)
    public AdminBannerVO update(long id, BannerSaveRequest req) {
        Banner b = require(id);
        apply(b, req);
        bannerMapper.updateById(b);
        return AdminBannerVO.of(b);
    }

    @Transactional
    @CacheEvict(cacheNames = CatalogService.CACHE_HOME, allEntries = true)
    public void setEnabled(long id, int enabled) {
        Banner b = require(id);
        b.setEnabled(enabled);
        bannerMapper.updateById(b);
    }

    @Transactional
    @CacheEvict(cacheNames = CatalogService.CACHE_HOME, allEntries = true)
    public void delete(long id) {
        require(id);
        bannerMapper.deleteById(id);
    }

    /** 调整顺序：传入全部轮播图 id，按传入顺序排 */
    @Transactional
    @CacheEvict(cacheNames = CatalogService.CACHE_HOME, allEntries = true)
    public List<AdminBannerVO> reorder(List<Long> ids) {
        List<Banner> all = bannerMapper.selectList(null);
        Set<Long> existing = new HashSet<>();
        all.forEach(b -> existing.add(b.getId()));
        if (ids == null || ids.size() != existing.size() || !existing.equals(new HashSet<>(ids))) {
            throw new BizException(ErrorCode.BAD_REQUEST, "轮播图列表已经变了，请刷新后再排");
        }
        for (int i = 0; i < ids.size(); i++) {
            Banner b = new Banner();
            b.setId(ids.get(i));
            b.setSort(i);
            bannerMapper.updateById(b);
        }
        return list();
    }

    private Banner require(long id) {
        Banner b = bannerMapper.selectById(id);
        if (b == null) throw new BizException(ErrorCode.NOT_FOUND, "轮播图不存在");
        return b;
    }

    private void apply(Banner b, BannerSaveRequest req) {
        String title = trim(req.title());
        String image = trim(req.image());
        if (title.isEmpty() && image.isEmpty()) {
            throw new BizException(ErrorCode.BAD_REQUEST, "请上传图片，或者至少填一个标题");
        }
        String link = trim(req.link());
        if (!link.isEmpty() && !CatalogService.CAT_DEALS.equals(link) && categoryMapper.selectById(link) == null) {
            throw new BizException(ErrorCode.BAD_REQUEST, "跳转的分类不存在：" + link);
        }
        b.setTitle(title);
        b.setTitleEn(trim(req.titleEn()));
        b.setSub(trim(req.sub()));
        b.setSubEn(trim(req.subEn()));
        b.setImage(image);
        b.setLinkCategoryId(link);
        if (req.enabled() != null) b.setEnabled(req.enabled());
    }

    private static String trim(String s) {
        return StringUtils.hasText(s) ? s.trim() : "";
    }
}
