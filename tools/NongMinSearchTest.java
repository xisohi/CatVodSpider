import com.github.catvod.spider.NongMin;

/** 4.4 真机验证：直接调 jar 内的 NongMin.searchContent（含兜底逻辑） */
public class NongMinSearchTest {

    public static void main(String[] args) throws Exception {
        String key = args != null && args.length > 0 ? args[0] : "古乐";
        try {
            long t0 = System.currentTimeMillis();
            NongMin spider = new NongMin();
            spider.init(null, "");
            System.out.println("[init] " + (System.currentTimeMillis() - t0) + "ms");

            t0 = System.currentTimeMillis();
            String json = spider.searchContent(key, false, "1");
            System.out.println("[search] " + (System.currentTimeMillis() - t0) + "ms key=" + key);
            System.out.println(json);
        } catch (Throwable t) {
            System.out.println("[FAIL] " + t);
            t.printStackTrace(System.out);
        }
    }
}
