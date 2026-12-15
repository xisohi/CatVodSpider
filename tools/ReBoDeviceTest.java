import com.github.catvod.spider.ReBo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public class ReBoDeviceTest {
    static void cut(String tag, String s) {
        System.out.println("== " + tag + " len=" + (s == null ? -1 : s.length()));
        if (s == null) return;
        System.out.println(s.length() > 700 ? s.substring(0, 700) + " ..." : s);
    }

    public static void main(String[] args) {
        try {
            ReBo spider = new ReBo();
            String home = spider.homeContent(true);
            cut("HOME", home);

            String video = spider.homeVideoContent();
            cut("VIDEO", video);

            HashMap<String, String> ext = new HashMap<>();
            ext.put("area", "大陆");
            cut("CAT", spider.categoryContent("10", "1", true, ext));

            String search = spider.searchContent("云初令", false);
            cut("SEARCH", search);

            String vodId = "";
            try {
                JSONArray list = new JSONObject(search).optJSONArray("list");
                if (list != null && list.length() > 0) vodId = list.getJSONObject(0).optString("vod_id");
            } catch (Exception e) {
                System.out.println("search parse err " + e);
            }
            System.out.println("vodId=" + vodId);

            List<String> ids = new ArrayList<>();
            ids.add(vodId);
            String detail = spider.detailContent(ids);
            cut("DETAIL", detail);

            // 取第一条线路第一集测试播放
            try {
                JSONObject vod = new JSONObject(detail).getJSONArray("list").getJSONObject(0);
                String from = vod.optString("vod_play_from");
                String urls = vod.optString("vod_play_url");
                System.out.println("from=" + from);
                String[] groups = urls.split("\\$\\$\\$");
                String[] flags = from.split("\\$\\$\\$");
                for (int i = 0; i < groups.length; i++) {
                    String[] eps = groups[i].split("#");
                    System.out.println("line" + i + " flag=" + flags[i] + " eps=" + eps.length + " ep0=" + eps[0].substring(0, Math.min(40, eps[0].length())));
                }
                // 测每条线路第一集
                for (int i = 0; i < groups.length; i++) {
                    String ep = groups[i].split("#")[0];
                    String id = ep.substring(ep.indexOf('$') + 1);
                    String play = spider.playerContent(flags[i], id, new ArrayList<String>());
                    cut("PLAY" + i + "-" + flags[i], play);
                }
            } catch (Exception e) {
                System.out.println("play err " + e);
            }
            System.out.println("DONE");
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }
}
