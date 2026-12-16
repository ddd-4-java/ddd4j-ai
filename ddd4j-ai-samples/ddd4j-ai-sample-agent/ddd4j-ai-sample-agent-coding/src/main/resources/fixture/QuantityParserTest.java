/** 复现现场异常并覆盖正常输入和缺失值。 */
public class QuantityParserTest {
    public static void main(String[] args) {
        check("N/A", 0);
        check(null, 0);
        check(" 12 ", 12);
        check("-1", 0);
        System.out.println("PASS 4/4");
    }

    private static void check(String value, int expected) {
        if (QuantityParser.parse(value) != expected) {
            throw new AssertionError("数量解析错误");
        }
    }
}
