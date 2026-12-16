public class PriceCalculatorTest {
    public static void main(String[] args) {
        check(0.10, 3, 0.30);
        check(0.07, 3, 0.21);
        check(19.95, 2, 39.90);
        check(9.99, 0, 0.0);
        System.out.println("PASS 4/4");
    }

    private static void check(double price, int count, double expected) {
        if (Double.compare(PriceCalculator.total(price, count), expected) != 0) {
            throw new AssertionError(price + " * " + count + " should be " + expected);
        }
    }
}
