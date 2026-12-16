import java.util.HashSet;
import java.util.Set;
import java.util.function.IntPredicate;

/** 在正确服务和预置缺陷服务上分别执行同一份测试，检查实际覆盖和检出能力。 */
public class BoundaryCasesTest {
    public static void main(String[] args) {
        Set<Integer> seen = new HashSet<>();
        IntPredicate correct = amount -> {
            seen.add(amount);
            return amount >= 100;
        };
        BoundaryCases.verify(correct);
        if (!seen.containsAll(Set.of(99, 100, 101))) {
            throw new AssertionError("缺少边界输入");
        }
        try {
            BoundaryCases.verify(amount -> amount > 100);
        } catch (AssertionError detected) {
            System.out.println("PASS 4/4");
            return;
        }
        throw new AssertionError("未检出门槛缺陷");
    }
}
