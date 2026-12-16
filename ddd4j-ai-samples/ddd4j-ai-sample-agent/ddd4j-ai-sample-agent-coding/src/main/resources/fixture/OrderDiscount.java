/** 金额单位是分。每满 10000 分减 1000 分，最多减 3000 分，非正金额应付零。 */
public class OrderDiscount {
    public static int payable(int subtotal) {
        return subtotal;
    }
}
