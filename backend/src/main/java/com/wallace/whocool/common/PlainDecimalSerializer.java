package com.wallace.whocool.common;

import java.math.BigDecimal;
import tools.jackson.databind.ser.std.ToStringSerializerBase;

/** 数量以普通十进制字符串传输，避免浏览器浮点损失和科学计数法。 */
public final class PlainDecimalSerializer extends ToStringSerializerBase {
    public PlainDecimalSerializer() {
        super(BigDecimal.class);
    }

    @Override
    public String valueToString(Object value) {
        return ((BigDecimal) value).toPlainString();
    }
}
