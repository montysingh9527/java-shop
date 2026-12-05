package com.auto.mall.api;


import cn.hutool.core.collection.CollectionUtil;
import com.auto.mall.api.req.BatchOrderReq;
import com.auto.mall.api.req.GoodsReq;
import com.auto.mall.api.req.ItemCollectionReq;
import com.auto.mall.api.req.OrderCancelBatchReq;
import com.auto.mall.api.req.OrderCancelReq;
import com.auto.mall.api.req.OrderReq;
import com.auto.mall.api.req.SellerGoodsReq;
import com.auto.mall.api.req.UserAddressReq;
import com.auto.mall.api.resp.PageResp;
import com.auto.mall.exception.MallToolGlobalException;
import com.auto.mall.response.JsonResponse;
import com.auto.mall.service.ItemService;
import com.auto.mall.service.OrderRecordService;
import com.auto.mall.utils.SpringUtil;
import com.auto.mall.utils.StringUtils;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import java.util.List;

@CrossOrigin
@RestController
@RequestMapping("/api/item")
public class ItemController {

    @Resource
    ItemService itemService;

    @Resource
    OrderRecordService singleTonOrderRecordService;

    @PostMapping("/collect")
    public JsonResponse collect(@RequestBody ItemCollectionReq req) {

        this.itemService.collect(req.getUrl(), req.getCategory());
        return JsonResponse.success();
    }

    @PostMapping("/order")
    public JsonResponse order(@RequestBody BatchOrderReq req) {

//        if (StringUtils.isEmpty(req.getCreateUser())) {
//            return JsonResponse.fail(500, "用户未登录");
//        }
        // todo 当前批量下单共享变量，有线程安全问题，先用原型规避
        try {
            SpringUtil.getBean(OrderRecordService.class).order(req);
        } catch (MallToolGlobalException e) {
            return JsonResponse.fail(500, e.getMessage());
        }

        return JsonResponse.success();
    }

    @PostMapping("/order/single")
    public JsonResponse order(@RequestBody OrderReq req) {
//        if (StringUtils.isEmpty(req.getCreateUser())) {
//            return JsonResponse.fail(500, "用户未登录");
//        }
        JsonResponse response = this.singleTonOrderRecordService.orderSingle(req);
        return response;
    }

    @PostMapping("/cancel")
    public JsonResponse cancel(@RequestBody OrderCancelReq req) {
        this.singleTonOrderRecordService.cancel(req.getOrderId());
        return JsonResponse.success();
    }

    @PostMapping("/cancelBatch")
    public JsonResponse cancel(@RequestBody OrderCancelBatchReq req) {
        List<String> orderIds = req.getOrderIds();
        if (CollectionUtil.isEmpty(orderIds)) {
            return JsonResponse.success();
        }
        orderIds.stream().forEach(singleTonOrderRecordService::cancel);
        return JsonResponse.success();
    }

    @PostMapping("/storage")
    public JsonResponse storage(@RequestBody GoodsReq req) {

        this.itemService.storage(req);
        return JsonResponse.success();
    }

    @PostMapping("/findCategoryList")
    public JsonResponse findCategoryList() {
        return JsonResponse.success(200, "", itemService.findCategoryList());

    }

    @PostMapping("/findPartyList")
    public JsonResponse findPartyList() {
        return JsonResponse.success(200, "", itemService.findPartyList());
    }


    @PostMapping("/findPartyCount")
    public JsonResponse findPartyCount() {
        return JsonResponse.success(200, "", itemService.findPartyCount());
    }


    @PostMapping("/findSellerList")
    public JsonResponse findSellerList(String loginPartyId) {
        return JsonResponse.success(200, "", itemService.findSellerList(loginPartyId));

    }

    @PostMapping("/findSellerGoodsList")
    public PageResp findSellerGoodsList(@RequestBody SellerGoodsReq req) {
        PageResp sellerGoodsList = itemService.findSellerGoodsList(req);
        return sellerGoodsList;
    }

    @PostMapping("/findUserAddressById")
    public JsonResponse findUserAddressById(@RequestBody UserAddressReq req) {
        return JsonResponse.success(200, "", itemService.findUserAddressById(req));
    }
}
