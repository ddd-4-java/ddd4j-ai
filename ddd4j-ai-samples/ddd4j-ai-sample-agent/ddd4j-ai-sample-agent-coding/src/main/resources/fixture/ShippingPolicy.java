/** 保留免运费判定结果，拆分成可命名的条件。 */
public class ShippingPolicy {
    public static boolean free(boolean member, int amount, boolean remote) {
        return !remote && ((member && amount >= 50) || amount >= 100);
    }
}
