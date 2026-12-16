import java.util.function.IntPredicate;

/** 补充边界测试。订单金额达到 100 元即可免运费，否则需要支付运费。 */
public class BoundaryCases {
    public static void verify(IntPredicate freeShipping) {
        // 补充对 99、100、101 三个金额的断言，预期不符时抛出 AssertionError。
    }
}
