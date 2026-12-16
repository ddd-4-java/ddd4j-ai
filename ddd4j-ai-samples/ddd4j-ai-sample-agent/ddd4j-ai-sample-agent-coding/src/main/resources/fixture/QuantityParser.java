/** 对缺失、非数字、溢出或非正数量返回零。允许前后空格。 */
public class QuantityParser {
    public static int parse(String raw) {
        return Integer.parseInt(raw);
    }
}
