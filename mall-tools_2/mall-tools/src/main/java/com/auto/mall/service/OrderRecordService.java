package com.auto.mall.service;

import cn.hutool.core.collection.CollectionUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.http.HttpUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.auto.mall.api.req.BatchOrderReq;
import com.auto.mall.api.req.ItemReq;
import com.auto.mall.api.req.OrderRecordReq;
import com.auto.mall.api.req.OrderReq;
import com.auto.mall.api.resp.GoodResp;
import com.auto.mall.api.resp.PageResp;
import com.auto.mall.api.resp.PartyResp;
import com.auto.mall.dto.LocalOrderResult;
import com.auto.mall.exception.MallToolGlobalException;
import com.auto.mall.mapper.OrderRecordMapper;
import com.auto.mall.model.OrderRecord;
import com.auto.mall.model.OrderTask;
import com.auto.mall.model.SellerGoods;
import com.auto.mall.response.JsonResponse;
import com.auto.mall.service.support.OrderItemBuilder;
import com.auto.mall.service.support.wheel.OrderTimeWheelScheduler;
import com.auto.mall.utils.StringUtils;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

import javax.annotation.Resource;
import java.math.BigDecimal;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;


/**
 * 此处暂时先用原型，单例下因为有共享变量，并发会导致程序错乱
 */
@Scope("prototype")
@Service
public class OrderRecordService extends ServiceImpl<OrderRecordMapper, OrderRecord> {

    private static final Logger logger = LoggerFactory.getLogger(OrderRecordService.class);
    public static final String SINGLE = "single";
    public static final String BATCH = "batch";


    private SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");

    @Resource
    GoodService goodService;

    @Resource
    private SellerGoodService sellerGoodService;

    @Resource
    OrderRecordDetailService recordDetailService;

    @Resource
    private SysParamService sysParamService;
    @Resource
    private CategoryService categoryService;

    @Resource
    private OrderTaskService orderTaskService;

    @Value("${mall.order.api}")
    private String api;

    OrderTimeWheelScheduler scheduler;

    Random random = new Random();

    private final int MIN_TO_SEC = 60;

    private long start_time;

    private long end_time;

    private long current_time;

    private long max_time;

    private int time_limit_min;

    private int time_limit_max;

    private BigDecimal price_min;

    private BigDecimal price_max;

    private BigDecimal order_amount;

    private BigDecimal total_amount = new BigDecimal(0);

    private List<GoodResp> items;
    private List<String> skuIds;
    private List<String> partyIds;

    private Set<String> order_party;

    public OrderRecordService() {
        this.scheduler = OrderTimeWheelScheduler.getInstance();
    }

    @Transactional
    public void order(BatchOrderReq req) {
        String[] datetime = req.getDatetime();
        BigDecimal[] price_limit = req.getPrice_limit();
        this.start_time = this.formatter(datetime[0]).getTime() / 1000;
        this.end_time = this.formatter(datetime[1]).getTime() / 1000;
        this.current_time = this.start_time - (System.currentTimeMillis() / 1000);
        this.max_time = this.end_time - (System.currentTimeMillis() / 1000);
//        this.time_limit_min = req.getTime_limit()[0];
//        this.time_limit_max = req.getTime_limit()[1];
        this.price_min = price_limit[0];
        this.price_max = price_limit[1];
        this.order_amount = new BigDecimal(0.00);
//        this.total_amount = req.getTotal_amount();
        this.partyIds = req.getPartyIds();
        this.skuIds = req.getSkuIds();
        this.items = this.goodService.selectGoodsByItemsAndSku(req.getItems(), req.getSkuIds());
        if (CollectionUtils.isEmpty(this.items)) {
            throw new MallToolGlobalException("没找到对应商品");
        }
        logger.info("进入");
        List<PartyResp> partyList = categoryService.findPartyList();
        if (CollectionUtils.isEmpty(partyList)) {
            throw new MallToolGlobalException("未找到虚拟用户");
        }
        int count = 0;
        int total_count = req.getTotal_count();
        List<OrderTask> orderTaskList = new ArrayList<>();
        logger.info("进入1");
        while (true) {
            logger.info("进入2");
            int p = random.nextInt(partyList.size());
            PartyResp partyResp = partyList.get(p);
            String partyId = partyResp.getPartyId();
            int i = random.nextInt(items.size());
            GoodResp goodResp = items.get(i);
            if (count >= total_count) {
                break;
            }
            BigDecimal sellingPrice = goodResp.getSellingPrice();
            if (sellingPrice.compareTo(new BigDecimal(0)) <= 0) {
                continue;
            }
            int calculateOrder = calculate_order(sellingPrice);
            BigDecimal currentAmount = sellingPrice.multiply(new BigDecimal(calculateOrder));
            if (currentAmount.compareTo(new BigDecimal(0)) == 0) {
                continue;
            }
            OrderTask orderTask = new OrderTask();
            orderTask.setAmount(currentAmount);
            orderTask.setCount(calculateOrder);
            orderTask.setDelay(new Date(next_time() * 1000));
            orderTask.setPartyId(partyId);
            orderTask.setSellerId(goodResp.getSellerId());

            // 当前逻辑看起来是每个用户对每种商品下单，和需求所描述的一个店铺一个订单有所区别
            String skuId = goodResp.getSkuId();
            String uuid = goodResp.getUuid() + "," + (StringUtils.isEmpty(skuId) ? "-1" : skuId);
            orderTask.setGoodInfo(uuid);
            orderTaskList.add(orderTask);
            total_amount = total_amount.add(currentAmount);
            count++;
            logger.info("进入3");
        }

//        this.order_party = new HashSet<>();
//        BigDecimal aveItemAmount = total_amount.divide(new BigDecimal(total_count), 2, RoundingMode.DOWN);
//        String floatRatio = sysParamService.getSysConfig(Constant.POS_ODER_FLOAT_RATIO);
//
//        BigDecimal floatAmount = aveItemAmount.multiply(new BigDecimal(floatRatio));
//
//        List<OrderItemBuilder> orderItemBuilders = new ArrayList<>();
//        int retry = 0;
//        if (CollectionUtil.isNotEmpty(this.items)) {
//            while (true) {
////                if (retry > 100) {
////                    break;
////                }
//                if (count >= total_count) {
//                    break;
//                }
//                if (this.current_time >= this.max_time) {
//                    break;
//                }
//                GoodResp good = this.poll_item();
//                String partyId = this.poll_party();
//                String sellerGoodsId = good.getUuid();
////                if (!this.order_party.add(partyId + sellerGoodsId)) {
////                    retry++;
////                    continue;
////                }
//                BigDecimal itemAmount = floatAmount.multiply(new BigDecimal(this.random.nextDouble())).add(aveItemAmount.subtract(floatAmount)).setScale(2, RoundingMode.DOWN);
//                total_amount = total_amount.subtract(itemAmount);
//                if (total_amount.compareTo(new BigDecimal(0)) < 0) {
//                    itemAmount = new BigDecimal(0).subtract(total_amount);
//                }
////                int item_count = this.calculate_order(good.getSellingPrice(),itemAmount);
//                if (itemAmount.compareTo(price_max) > 0) {
//                    itemAmount = price_max;
//                }
//                if (itemAmount.compareTo(price_min) < 0) {
//                    itemAmount = price_min;
//                }
//                int item_count = itemAmount.divide(good.getSellingPrice(), 2, RoundingMode.FLOOR).intValue();
////                if (item_count == 0) {
////                    retry++;
////                    if (retry > 50) {
////                        break;
////                    }
////                    continue;
////                }
//                this.current_time = this.current_time + next_time() * MIN_TO_SEC;
//
////                item_count = calculate_order(item_count, good.getSelling_price());
//                BigDecimal current_amount = good.getSellingPrice().multiply(new BigDecimal(item_count));
//                if (this.order_amount.add(current_amount).compareTo(req.getTotal_amount()) > 0) {
//                    break;
//                }
//                this.order_amount = this.order_amount.add(current_amount);
//                count++;
//                // 当前逻辑看起来是每个用户对每种商品下单，和需求所描述的一个店铺一个订单有所区别
//                String skuId = good.getSkuId();
//                String uuid = sellerGoodsId + "," + (StringUtils.isEmpty(skuId) ? "-1" : skuId);
//                orderItemBuilders.add(new OrderItemBuilder(this.current_time, partyId, uuid, good.getSellerId(), item_count, current_amount));
//            }
//        }
        if (CollectionUtil.isNotEmpty(orderTaskList)) {
            OrderRecord record = new OrderRecord();
            record.setStart_time(new Date(this.start_time * 1000));
            record.setEnd_time(new Date(this.end_time * 1000));
            record.setOrder_spacing_start(this.time_limit_min);
            record.setOrder_spacing_end(this.time_limit_max);
            record.setBuy_amount_start(this.price_min);
            record.setBuy_amount_end(this.price_max);
            record.setLump_amount(this.total_amount);
            record.setStatus(1);
            record.setOrder_amount(this.order_amount);
            record.setType(BATCH);
            record.setCreateTime(new Date());
            record.setCreateUser(req.getCreateUser());
            // 订单总量为任务总量
            record.setOrderNumAll(orderTaskList.size());
            this.getBaseMapper().insert(record);
            String orderId = record.getId();
//            this.create_order(orderId, orderItemBuilders);
            saveOrderTask(orderId, orderTaskList);
        }
    }

    private void saveOrderTask(String orderId, List<OrderTask> orderTaskList) {
        for (OrderTask orderTask : orderTaskList) {
            orderTask.setOrderId(orderId);
            orderTask.setStatus(0);
            orderTaskService.save(orderTask);
        }
    }

    /**
     * @param key
     * @param uuid
     * @param count
     * @param amount
     * @param orderIds
     */
    @Transactional
    public void updateItem(String key, String uuid, int count, BigDecimal amount, Set<String> orderIds) {
        OrderRecord record = this.getBaseMapper().selectById(key);
        if (null != record) {
            logger.info("update order record:[orderId=>{}, itemId=>{}, count=>{}, amount=>{}]", key);
            BigDecimal order_amount = record.getOrder_amount();
            Integer order_num = record.getOrder_num();
            order_num += 1;
            order_amount = order_amount.add(amount);
            record.setOrder_amount(order_amount);
            record.setOrder_num(order_num);
            if (order_num.equals(record.getOrderNumAll())) {
                record.setStatus(2);
            }
            String orderIdsOrigin = record.getOrderIds();
            if (StringUtils.isEmpty(orderIdsOrigin)) {
                orderIdsOrigin = orderIds.stream().collect(Collectors.joining(","));
                record.setOrderIds(orderIdsOrigin);
            } else {
//                List<String> orderIdList = StrSplitter.split(orderIdsOrigin, ",", true, true);
//                orderIds.addAll(orderIdList);
                record.setOrderIds(orderIds.stream().collect(Collectors.joining(",")));
            }
            this.getBaseMapper().updateById(record);
        }
        this.goodService.getBaseMapper().updateVieNumber(uuid, count * 2);
    }

    /**
     * 新增单笔下单记录
     *
     * @param req
     */
    public OrderRecord recordSingleNew(OrderReq req) {
        OrderRecord record = new OrderRecord();
        record.setLump_amount(this.total_amount);
        record.setStatus(1);
        record.setOrder_amount(this.order_amount);
        record.setType(SINGLE);
        record.setCreateTime(new Date());
        // 订单总量为任务总量,单个订单的时候，多少个店铺就有多少个订单
        List<String> itemIds = req.getItems().stream().map(ItemReq::getItemId).collect(Collectors.toList());
        long sellersCount = sellerGoodService.getBaseMapper().selectBatchIds(itemIds).stream().map(SellerGoods::getSellerId).distinct().count();
        record.setOrderNumAll((int) sellersCount);
        record.setCreateUser(req.getCreateUser());
        this.getBaseMapper().insert(record);
        return record;

    }

    @Transactional
    public JsonResponse orderSingle(OrderReq req) {
        OrderRecord record = recordSingleNew(req);

        JsonResponse response = JsonResponse.success();
        List<ItemReq> items = req.getItems();
        if (CollectionUtil.isNotEmpty(items)) {
            String uuid = "";
            String num = "";
            for (ItemReq item : items) {
                uuid += item.getItemId() + "," + (StringUtils.isEmpty(item.getSkuId()) ? "-1" : item.getSkuId()) + ",";
                num += item.getCount() + ",";
            }
            if (StrUtil.isNotBlank(uuid)) {
                uuid = uuid.substring(0, uuid.length() - 1);

            }
            if (StrUtil.isNotBlank(num)) {
                num = num.substring(0, num.length() - 1);
            }
            String post = HttpUtil.post(api + "?partyId=" + req.getPartyId() + "&uuid=" + uuid + "&num=" + num, "", 5000);
            logger.info("execute batch order:[ partyId=>{},uuid=>{}, count=>{}, response:[{}]",
                    req.getPartyId(), uuid, num, post);
            try {
                JSONObject object = JSONUtil.parseObj(post);
                String code = object.get("code", String.class);

                response = JsonResponse.success(Integer.valueOf(object.get("code", String.class)),
                        object.get("msg", String.class), object.get("data", Object.class));
                if (!"0".equalsIgnoreCase(code)) {
                    updateStatus(record.getId(), 3);
                    return response;
                }
                JSONObject data = JSONUtil.parseObj(object.get("data"));
                List<LocalOrderResult> orderList = data.getBeanList("orderList", LocalOrderResult.class);
                Set<String> orderSuccess = orderList.stream()
                        .filter(o -> o != null && StringUtils.isNotEmpty(o.getOrderId()))
                        .map(LocalOrderResult::getOrderId)
                        .collect(Collectors.toSet());
                String orderIds = orderSuccess.stream().collect(Collectors.joining(","));
                updateSingleSuccess(record.getId(), orderIds);
            } catch (Exception e) {
                JsonResponse.success(-1, "下单失败");
                updateStatus(record.getId(), 3);
            }

        }
        return response;
    }

    /**
     * 更新单次下单成功
     *
     * @param orderRecordId
     * @param orderIds
     */
    public void updateSingleSuccess(String orderRecordId, String orderIds) {
        UpdateWrapper updateWrapper = new UpdateWrapper();
        updateWrapper.eq("uuid", orderRecordId);
        updateWrapper.set("order_ids", orderIds);
        updateWrapper.set("status", 2);
        getBaseMapper().update(new OrderRecord(), updateWrapper);
    }

    /**
     * 啊跟新状态
     *
     * @param orderRecordId
     * @param status
     */
    public void updateStatus(String orderRecordId, int status) {
        UpdateWrapper updateWrapper = new UpdateWrapper();
        updateWrapper.eq("uuid", orderRecordId);
        updateWrapper.set("status", status);
        getBaseMapper().update(new OrderRecord(), updateWrapper);
    }

    private void create_order(String orderId, List<OrderItemBuilder> orderItemBuilders) {
        for (OrderItemBuilder builder : orderItemBuilders) {
            builder.setOrderId(orderId);
            builder.setApi(api);
            builder.setOrderRecordService(this);
            builder.setRecordDetailService(recordDetailService);
            this.scheduler.schedule(orderId, builder, builder.getDelay(), TimeUnit.SECONDS);
            logger.info("register order:[orderId=>{}, partyId=>{}, uuid=>{}, count={}, amount=>{}, delay=>{}]",
                    orderId, builder.getPartyId(), builder.getUuid(), builder.getCount(), builder.getAmount(), builder.getDelay());
        }
    }

    private long next_time() {
        long nextLong = this.random.nextLong();
        nextLong = Math.abs(nextLong) % (start_time - end_time + 1) + start_time;
        return nextLong == 0L ? this.start_time : nextLong;
    }

    private GoodResp poll_item() {
        int size = this.items.size();
        int nextInt = this.random.nextInt(size);
        return this.items.get(nextInt);
    }

    private int calculate_order(BigDecimal price) {
        int min_count = this.price_min.divide(price, BigDecimal.ROUND_FLOOR).intValue();
        int max_count = this.price_max.divide(price, BigDecimal.ROUND_FLOOR).intValue();
        if (max_count == 0) {
            return 0;
        }
        if (max_count - min_count == 0) {
            return 1;
        }
        int count = this.random.nextInt(max_count - min_count) + min_count;
        return count == 0 ? 1 : count;
    }

    private String poll_party() {
        int size = this.partyIds.size();
        return this.partyIds.get(this.random.nextInt(size));
    }

    private Date formatter(String varchar) {
        Date currentDate = new Date();
        try {
            Date date = format.parse(varchar);
            if (date.after(currentDate)) {
                currentDate = date;
            }
        } catch (ParseException e) {
            e.printStackTrace();
        }
        return currentDate;
    }

    @Transactional
    public void cancel(String orderId) {
        OrderRecord record = this.getBaseMapper().selectById(orderId);
        if (null != record) {
            Date end_time = record.getEnd_time();
            if (end_time != null && end_time.after(new Date())) {
                LambdaUpdateWrapper<OrderTask> updateWrapper = new LambdaUpdateWrapper<>();
                updateWrapper.eq(OrderTask::getStatus, 0);
                updateWrapper.eq(OrderTask::getOrderId, record.getId());
                updateWrapper.set(OrderTask::getStatus, 1);
                orderTaskService.update(updateWrapper);
            }
            record.setStatus(5);
            this.getBaseMapper().updateById(record);
        }
    }

    /**
     * 分页查询
     *
     * @param req
     * @return
     */
    @Transactional(readOnly = true)
    public PageResp<OrderRecord> findOrderRecordByPage(OrderRecordReq req) {
        Page page = req.getPage();
        String status = req.getStatus();
        String id = req.getId();
        String startTime = req.getStartTime();
        String endTime = req.getEndTime();
        QueryWrapper<OrderRecord> queryWrapper = new QueryWrapper<OrderRecord>();
//        if(StringUtils.isAllEmpty(id, startTime, endTime, status)){
//            // 入参不传，不显示数据，带确定
//            queryWrapper.ne("1", 1);
//        }
        queryWrapper.eq(StringUtils.isNotEmpty(id), "uuid", id);
        queryWrapper.eq(!"-2".equals(status), "status", status);
        queryWrapper.eq("type", "batch");
        queryWrapper.ge(StringUtils.isNotEmpty(startTime), "create_time", startTime);
        queryWrapper.le(StringUtils.isNotEmpty(endTime), "create_time", endTime);
        queryWrapper.orderByDesc("create_time");

        List records = getBaseMapper().selectPage(page, queryWrapper).getRecords();
        return new PageResp<>(page, records);
    }

    public static void main(String[] args) {
        Map<String, Integer> map = new LinkedHashMap<>();
        map.put("L1", 40);
        map.put("L2", 30);
        map.put("L3", 40);
        map.put("L4", 60);

        List<Map.Entry<String, Integer>> entrySet = new ArrayList<>(map.entrySet());
        for (int i = 0; i < entrySet.size(); i++) {
            for (int j = i + 1; j < entrySet.size(); j++) {
                if (entrySet.get(i).getValue() >= entrySet.get(j).getValue()) {
                    System.out.println("数据校验不合格，" + entrySet.get(i).getKey() + " 大于等于 " + entrySet.get(j).getKey());
                }
            }
        }


    }

}
