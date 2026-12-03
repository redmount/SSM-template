package com.redmount.template.configurer;

import com.alibaba.fastjson2.JSONWriter;
import com.alibaba.fastjson2.filter.PropertyPreFilter;


public class FastJsonPropertyPreFilter implements PropertyPreFilter {
    @Override
    public boolean process(JSONWriter jsonWriter, Object object, String name) {
        return !name.endsWith("Pk") && !name.equals("created") && !name.equals("updated") && !name.equals("deleted");
    }
}