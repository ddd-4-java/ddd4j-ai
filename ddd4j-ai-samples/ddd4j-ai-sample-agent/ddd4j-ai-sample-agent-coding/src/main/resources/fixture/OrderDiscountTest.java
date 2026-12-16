/** 检查负值、门槛、连续优惠和封顶。 */
public class OrderDiscountTest {
    public static void main(String[] args) {
        check(-10, 0);
        check(9999, 9999);
        check(20000, 18000);
        check(46199, 43199);
        System.out.println("PASS 4/4");
    }

    private static void check(int input, int expected) {
        if (OrderDiscount.payable(input) != expected) {
            throw new AssertionError("应付金额不正确 " + input);
        }
    }
}
