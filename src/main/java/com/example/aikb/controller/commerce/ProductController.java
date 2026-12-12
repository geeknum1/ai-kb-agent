package com.example.aikb.controller.commerce;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.model.entity.BizProduct;
import com.example.aikb.service.AuditService;
import com.example.aikb.service.commerce.ProductService;
import lombok.RequiredArgsConstructor;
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
@RequestMapping("/api/product")
@RequiredArgsConstructor
public class ProductController {

    private final ProductService productService;
    private final AuditService auditService;

    @GetMapping
    public Result<List<BizProduct>> list(@RequestParam(value = "keyword", required = false) String keyword,
                                         @RequestParam(value = "status", required = false) String status) {
        return Result.ok(productService.list(tenant(), keyword, status));
    }

    @GetMapping("/{id}")
    public Result<BizProduct> detail(@PathVariable("id") Long id) {
        return Result.ok(productService.require(tenant(), id));
    }

    @PostMapping
    public Result<BizProduct> create(@RequestBody BizProduct product) {
        BizProduct created = productService.create(tenant(), product);
        auditService.record(AuditService.PRODUCT_CREATE, created.getSku(),
                "新建商品 " + created.getName() + "，价格=" + created.getPrice(), true);
        return Result.ok(created);
    }

    @PutMapping("/{id}")
    public Result<BizProduct> update(@PathVariable("id") Long id, @RequestBody BizProduct product) {
        BizProduct updated = productService.update(tenant(), id, product);
        auditService.record(AuditService.PRODUCT_UPDATE, "product:" + id,
                "更新商品 " + updated.getSku() + "，库存=" + updated.getStock()
                        + "，价格=" + updated.getPrice(), true);
        return Result.ok(updated);
    }

    @PostMapping("/{id}/status")
    public Result<BizProduct> changeStatus(@PathVariable("id") Long id,
                                           @RequestParam("status") String status) {
        BizProduct updated = productService.changeStatus(tenant(), id, status);
        auditService.record(AuditService.PRODUCT_STATUS_CHANGE, "product:" + id,
                "商品 " + updated.getSku() + " 状态改为 " + status, true);
        return Result.ok(updated);
    }

    private String tenant() {
        return AuthContext.require().tenantId();
    }
}
