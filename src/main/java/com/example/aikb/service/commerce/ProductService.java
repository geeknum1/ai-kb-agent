package com.example.aikb.service.commerce;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.example.aikb.common.BizException;
import com.example.aikb.mapper.BizProductMapper;
import com.example.aikb.model.entity.BizProduct;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

@Service
@RequiredArgsConstructor
public class ProductService {

    private final BizProductMapper productMapper;

    public List<BizProduct> list(String tenantId, String keyword, String status) {
        return productMapper.selectList(new LambdaQueryWrapper<BizProduct>()
                .eq(BizProduct::getTenantId, tenantId)
                .eq(StringUtils.hasText(status), BizProduct::getStatus, status)
                .and(StringUtils.hasText(keyword),
                        w -> w.like(BizProduct::getName, keyword).or().like(BizProduct::getSku, keyword))
                .orderByDesc(BizProduct::getId));
    }

    public BizProduct getBySku(String tenantId, String sku) {
        BizProduct p = productMapper.selectOne(new LambdaQueryWrapper<BizProduct>()
                .eq(BizProduct::getTenantId, tenantId)
                .eq(BizProduct::getSku, sku)
                .last("limit 1"));
        if (p == null) {
            throw new BizException(404, "商品不存在：" + sku);
        }
        return p;
    }

    public BizProduct create(String tenantId, BizProduct product) {
        if (!StringUtils.hasText(product.getSku()) || !StringUtils.hasText(product.getName())) {
            throw new BizException(400, "sku 与名称不能为空");
        }
        Long exists = productMapper.selectCount(new LambdaQueryWrapper<BizProduct>()
                .eq(BizProduct::getTenantId, tenantId)
                .eq(BizProduct::getSku, product.getSku()));
        if (exists != null && exists > 0) {
            throw new BizException(409, "sku 已存在：" + product.getSku());
        }
        product.setId(null);
        product.setTenantId(tenantId);
        if (product.getStatus() == null) {
            product.setStatus("ON_SALE");
        }
        if (product.getStock() == null) {
            product.setStock(0);
        }
        productMapper.insert(product);
        return product;
    }

    public BizProduct update(String tenantId, Long id, BizProduct patch) {
        BizProduct current = require(tenantId, id);
        current.setName(patch.getName() == null ? current.getName() : patch.getName());
        current.setCategory(patch.getCategory() == null ? current.getCategory() : patch.getCategory());
        current.setPrice(patch.getPrice() == null ? current.getPrice() : patch.getPrice());
        current.setStock(patch.getStock() == null ? current.getStock() : patch.getStock());
        current.setStatus(patch.getStatus() == null ? current.getStatus() : patch.getStatus());
        productMapper.updateById(current);
        return current;
    }

    public BizProduct changeStatus(String tenantId, Long id, String status) {
        BizProduct p = require(tenantId, id);
        if (!"ON_SALE".equals(status) && !"OFF_SALE".equals(status)) {
            throw new BizException(400, "非法状态：" + status);
        }
        p.setStatus(status);
        productMapper.updateById(p);
        return p;
    }

    public BizProduct require(String tenantId, Long id) {
        BizProduct p = productMapper.selectOne(new LambdaQueryWrapper<BizProduct>()
                .eq(BizProduct::getTenantId, tenantId).eq(BizProduct::getId, id));
        if (p == null) {
            throw new BizException(404, "商品不存在：" + id);
        }
        return p;
    }

    /** 下单扣库存：条件更新，库存不足时返回 0 行。 */
    public void deductStock(String tenantId, String sku, int qty) {
        int rows = productMapper.update(null, new LambdaUpdateWrapper<BizProduct>()
                .setSql("stock = stock - " + qty)
                .eq(BizProduct::getTenantId, tenantId)
                .eq(BizProduct::getSku, sku)
                .ge(BizProduct::getStock, qty));
        if (rows != 1) {
            throw new BizException(409, "库存不足：" + sku);
        }
    }

    public void restoreStock(String tenantId, String sku, int qty) {
        productMapper.update(null, new LambdaUpdateWrapper<BizProduct>()
                .setSql("stock = stock + " + qty)
                .eq(BizProduct::getTenantId, tenantId)
                .eq(BizProduct::getSku, sku));
    }
}