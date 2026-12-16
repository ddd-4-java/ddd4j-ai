package io.ddd4j.ai.extension.ocr.service;

import org.springframework.util.StringUtils;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Objects;

/**
 * 正金额报销发票。原始模型输出不能直接用于汇总，先逐项校验再创建对象。
 */
public final class Invoice {

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private final String invoiceNumber;
    private final String seller;
    private final BigDecimal amount;
    private final LocalDate date;

    private Invoice(String invoiceNumber, String seller, BigDecimal amount, LocalDate date) {
        this.invoiceNumber = invoiceNumber;
        this.seller = seller;
        this.amount = amount;
        this.date = date;
    }

    /**
     * 从单个 JSON 对象读取票号、销售方、正金额和开票日期。
     *
     * @param source 视觉模型返回的原始 JSON
     * @return 校验后的发票
     * @throws IllegalArgumentException 数据不完整或字段值无效
     */
    public static Invoice parse(String source) {
        JsonNode root = parseObject(source);
        String number = field(root, "invoiceNumber");
        String seller = field(root, "seller");
        JsonNode money = root.path("amount");
        String raw = money.isNumber() ? money.asString() : field(root, "amount");
        if (!raw.matches("(0|[1-9][0-9]{0,11})([.][0-9]{1,2})?")) {
            throw new IllegalArgumentException("金额应为最多十二位整数、两位小数的十进制数");
        }
        BigDecimal amount = new BigDecimal(raw);
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("报销金额必须大于零");
        }
        try {
            LocalDate date = LocalDate.parse(field(root, "date"));
            if (date.getYear() < 1 || date.isAfter(LocalDate.now())) {
                throw new IllegalArgumentException("开票日期超出有效范围");
            }
            return new Invoice(number, seller, amount, date);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("开票日期应为有效的 yyyy-MM-dd");
        }
    }

    static JsonNode parseObject(String source) {
        if (StringUtils.hasText(source) && source.length() <= 65536) {
            try {
                JsonNode root = JSON.readTree(source);
                if (Objects.nonNull(root) && root.isObject() && !root.isEmpty()) {
                    return root;
                }
            } catch (JacksonException ex) {
                // 不把含有票据原文的 Jackson 异常写入上层日志。
            }
        }
        throw new IllegalArgumentException("需要单个非空 JSON 对象，禁止重复字段或多余文本");
    }

    private static String field(JsonNode root, String name) {
        JsonNode node = root.path(name);
        if (!node.isString() || !StringUtils.hasText(node.asString()) || node.asString().length() > 128
                || node.asString().chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("票据字段无效 " + name);
        }
        return node.asString().strip();
    }

    /**
     * 获取发票号码，保留前导零。
     *
     * @return 原始票号
     */
    public String getInvoiceNumber() {
        return invoiceNumber;
    }

    /**
     * 获取销售方名称。
     *
     * @return 开票方
     */
    public String getSeller() {
        return seller;
    }

    /**
     * 获取含税金额，单位为元。
     *
     * @return 校验后的价税合计
     */
    public BigDecimal getAmount() {
        return amount;
    }

    /**
     * 获取开票日期。
     *
     * @return 按日计的日期
     */
    public LocalDate getDate() {
        return date;
    }
}
