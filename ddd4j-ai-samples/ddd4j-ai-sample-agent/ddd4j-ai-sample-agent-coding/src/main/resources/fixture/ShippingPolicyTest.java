/** 四种会员与地区组合，对每个金额逐一比对原规则。 */
public class ShippingPolicyTest {
    public static void main(String[] args) {
        for (boolean member : new boolean[]{true, false}) {
            for (boolean remote : new boolean[]{true, false}) {
                for (int amount = -5; amount <= 200; amount++) {
                    boolean expected = !remote && amount >= (member ? 50 : 100);
                    if (ShippingPolicy.free(member, amount, remote) != expected) {
                        throw new AssertionError("重构改变了免运费规则");
                    }
                }
            }
        }
        if (args.length > 0 && ShippingPolicy.class.getDeclaredMethods().length < 2) {
            throw new AssertionError("候选代码需要抽取独立方法");
        }
        System.out.println("PASS 4/4");
    }
}
