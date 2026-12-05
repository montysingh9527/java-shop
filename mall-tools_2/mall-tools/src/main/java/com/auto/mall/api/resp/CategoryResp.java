package com.auto.mall.api.resp;

import lombok.Data;

import java.io.Serializable;

@Data
public class CategoryResp implements Serializable {

    private String categoryId;

    private String categoryName;
}