import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** 仅供静态审查的示例，读取第一行并去除首尾空白。 */
public class ImportReader {
    public static String first(Path file) throws IOException {
        BufferedReader input = Files.newBufferedReader(file);
        return input.readLine().trim();
    }
}
