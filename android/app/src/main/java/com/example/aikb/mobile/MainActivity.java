package com.example.aikb.mobile;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.UUID;

/**
 * 原生 Android 客户端（无 WebView、无 androidx）：
 * 登录、知识问答、业务 Agent、知识库浏览、命中测试、账号设置。
 * 界面全部用系统控件按控制台同一套暖纸配色、18dp 圆角与衬线标题搭建。
 */
public class MainActivity extends Activity {

    /* 与控制台一致的暖纸配色 */
    private static final int C_BG = 0xFFFAF7F0;
    private static final int C_PANEL = 0xFFFFFDF9;
    private static final int C_LINE = 0x1A5A4432;
    private static final int C_TEXT = 0xFF2B2420;
    private static final int C_MUTED = 0xFF6F6459;
    private static final int C_FAINT = 0xFF8A7F73;
    private static final int C_ACCENT = 0xFF9E3B22;
    private static final int C_ACCENT_SOFT = 0x149E3B22;
    private static final int C_GOLD = 0xFFB4732F;
    private static final int C_GOLD_SOFT = 0x1AB4732F;
    private static final int C_DANGER = 0xFFB23A2E;
    private static final int C_WHITE = 0xFFFFFFFF;

    private static final String[] TAB_TITLES = {"知识问答", "业务 Agent", "知识库", "我的"};

    private SharedPreferences prefs;
    private String sessionId;

    private LinearLayout root;
    private FrameLayout content;
    private TextView subtitleView;
    private final TextView[] navItems = new TextView[4];
    private int currentTab = -1;

    private LinearLayout qaView;
    private LinearLayout qaList;
    private ScrollView qaScroll;
    private EditText qaInput;

    private LinearLayout agentView;
    private LinearLayout agentList;
    private ScrollView agentScroll;
    private EditText agentInput;

    private LinearLayout kbView;
    private LinearLayout kbList;
    private LinearLayout hitResult;
    private EditText hitInput;
    private TextView kbSummary;
    private boolean kbLoaded;

    private LinearLayout meView;
    private EditText serverInput;
    private TextView profileLine;
    private TextView tenantLine;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("aikb", Context.MODE_PRIVATE);
        Api.baseUrl = prefs.getString("base", Api.baseUrl);
        Api.token = prefs.getString("token", null);
        sessionId = UUID.randomUUID().toString();

        Window window = getWindow();
        window.setStatusBarColor(C_BG);
        window.setNavigationBarColor(C_BG);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (Build.VERSION.SDK_INT >= 23) {
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }

        if (Api.token == null || Api.token.isEmpty()) {
            showLogin();
        } else {
            showShell();
        }
    }

    /* ============================ 登录 ============================ */

    private void showLogin() {
        root = column();
        root.setBackgroundColor(C_BG);
        root.setPadding(dp(24), dp(56), dp(24), dp(24));

        ScrollView scroll = new ScrollView(this);
        LinearLayout page = column();
        page.setPadding(0, 0, 0, dp(24));

        TextView title = label("Mucha", 32, C_TEXT, true, true);
        title.setLetterSpacing(0.02f);
        page.addView(title);

        TextView sub = label("企业知识中枢 · 私有知识库与业务 Agent", 12, C_MUTED, false, false);
        sub.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams subParams = wrap();
        subParams.topMargin = dp(8);
        page.addView(sub, subParams);

        LinearLayout card = card();
        LinearLayout.LayoutParams cardParams = match();
        cardParams.topMargin = dp(32);
        page.addView(card, cardParams);

        card.addView(fieldLabel("服务地址"));
        final EditText server = input(Api.baseUrl, "http://106.55.27.83");
        server.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        server.setSingleLine(true);
        card.addView(server);

        card.addView(fieldLabel("账号"));
        final EditText username = input(prefs.getString("lastUser", "admin"), "admin");
        username.setSingleLine(true);
        card.addView(username);

        card.addView(fieldLabel("密码"));
        final EditText password = input("", "admin123");
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setSingleLine(true);
        card.addView(password);

        final TextView error = label("", 12, C_DANGER, false, false);
        error.setVisibility(View.GONE);
        LinearLayout.LayoutParams errParams = wrap();
        errParams.topMargin = dp(10);
        card.addView(error, errParams);

        final TextView loginButton = primaryButton("登 录");
        LinearLayout.LayoutParams btnParams = match();
        btnParams.topMargin = dp(18);
        card.addView(loginButton, btnParams);

        TextView hint = label("默认账号 admin / admin123，演示账号 demo / demo123", 11, C_FAINT, false, false);
        LinearLayout.LayoutParams hintParams = wrap();
        hintParams.topMargin = dp(18);
        page.addView(hint, hintParams);

        scroll.addView(page, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        loginButton.setOnClickListener(v -> {
            final String base = server.getText().toString().trim();
            final String user = username.getText().toString().trim();
            final String pass = password.getText().toString();
            if (base.isEmpty() || user.isEmpty() || pass.isEmpty()) {
                error.setText("请填写服务地址、账号与密码");
                error.setVisibility(View.VISIBLE);
                return;
            }
            error.setVisibility(View.GONE);
            loginButton.setText("登录中…");
            loginButton.setEnabled(false);
            new Thread(() -> {
                try {
                    JSONObject data = Api.login(base, user, pass);
                    final JSONObject u = data.optJSONObject("user");
                    prefs.edit()
                            .putString("base", base)
                            .putString("token", data.optString("token", ""))
                            .putString("lastUser", user)
                            .putString("username", u == null ? user : u.optString("username", user))
                            .putString("displayName", u == null ? "" : u.optString("displayName", ""))
                            .putString("role", u == null ? "" : u.optString("role", ""))
                            .putString("tenant", u == null ? "" : u.optString("tenantId", ""))
                            .apply();
                    Api.baseUrl = base;
                    Api.token = data.optString("token", "");
                    runOnUiThread(this::showShell);
                } catch (final Exception e) {
                    runOnUiThread(() -> {
                        loginButton.setText("登 录");
                        loginButton.setEnabled(true);
                        error.setText(e.getMessage() == null ? "登录失败" : e.getMessage());
                        error.setVisibility(View.VISIBLE);
                    });
                }
            }).start();
        });

        setContentView(root);
    }

    /* ============================ 主框架 ============================ */

    private void showShell() {
        root = column();
        root.setBackgroundColor(C_BG);

        LinearLayout header = column();
        header.setPadding(dp(20), dp(16), dp(20), dp(12));
        header.setBackgroundColor(C_BG);

        LinearLayout titleRow = row();
        LinearLayout titleBox = column();
        TextView title = label("Mucha", 22, C_TEXT, true, true);
        title.setLetterSpacing(0.02f);
        titleBox.addView(title);
        subtitleView = label(TAB_TITLES[0], 11, C_MUTED, false, false);
        subtitleView.setLetterSpacing(0.10f);
        LinearLayout.LayoutParams stParams = wrap();
        stParams.topMargin = dp(2);
        titleBox.addView(subtitleView, stParams);
        titleRow.addView(titleBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView userPill = label(displayName(), 11, C_ACCENT, false, false);
        userPill.setBackground(box(C_ACCENT_SOFT, 0, 20));
        userPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        titleRow.addView(userPill);
        header.addView(titleRow);
        root.addView(header);

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        View divider = new View(this);
        divider.setBackgroundColor(C_LINE);
        root.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout navBar = row();
        navBar.setBackgroundColor(C_PANEL);
        navBar.setElevation(dp(8));
        navBar.setPadding(0, dp(4), 0, dp(6));
        for (int i = 0; i < TAB_TITLES.length; i++) {
            final int index = i;
            TextView item = label(TAB_TITLES[i], 12, C_MUTED, false, false);
            item.setGravity(Gravity.CENTER);
            item.setBackground(rippleDrawable(0x00000000, 0, 12, 0x14000000));
            item.setClickable(true);
            item.setFocusable(true);
            item.setPadding(0, dp(12), 0, dp(12));
            item.setOnClickListener(v -> switchTab(index));
            navItems[i] = item;
            navBar.addView(item, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        root.addView(navBar);

        setContentView(root);
        switchTab(0);
    }

    private void switchTab(int index) {
        if (index == currentTab) {
            return;
        }
        currentTab = index;
        if (subtitleView != null) {
            subtitleView.setText(TAB_TITLES[index]);
        }
        for (int i = 0; i < navItems.length; i++) {
            navItems[i].setTextColor(i == index ? C_ACCENT : C_MUTED);
            navItems[i].setTypeface(i == index ? serifBold() : sans());
        }
        content.removeAllViews();
        View view;
        switch (index) {
            case 1:
                view = agentView();
                break;
            case 2:
                view = kbView();
                loadDocs();
                break;
            case 3:
                view = meView();
                break;
            default:
                view = qaView();
                break;
        }
        content.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        view.setAlpha(0f);
        view.animate().alpha(1f).setDuration(150).start();
    }

    /* ============================ 知识问答 ============================ */

    private View qaView() {
        if (qaView == null) {
            qaView = column();
            qaScroll = new ScrollView(this);
            qaScroll.setFillViewport(true);
            qaList = column();
            qaList.setPadding(dp(16), dp(14), dp(16), dp(14));
            qaScroll.addView(qaList, new ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            qaView.addView(qaScroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            qaInput = input("", "问点什么，例如：退款政策是怎么规定的");
            qaInput.setMaxLines(4);
            qaView.addView(composer(qaInput, this::sendQa));

            addBubble(qaList, "知识库已就绪。可以直接问制度、流程、条款，回答会标注来源切片。", false, C_MUTED);
        }
        return qaView;
    }

    private void sendQa() {
        final String question = qaInput.getText().toString().trim();
        if (question.isEmpty()) {
            return;
        }
        qaInput.setText("");
        addBubble(qaList, question, true, 0);
        final TextView loading = addBubble(qaList, "正在检索知识库…", false, C_FAINT);
        scrollToEnd(qaScroll);
        new Thread(() -> {
            try {
                final JSONObject data = Api.ask(question, sessionId, 5);
                final String answer = data.optString("answer", "");
                final boolean refused = data.optBoolean("refused", false);
                final StringBuilder sources = new StringBuilder();
                JSONArray array = data.optJSONArray("sources");
                if (array != null) {
                    for (int i = 0; i < array.length(); i++) {
                        JSONObject s = array.optJSONObject(i);
                        if (s == null) {
                            continue;
                        }
                        sources.append("〔").append(i + 1).append("〕")
                                .append(s.optString("fileName", ""))
                                .append(" · ").append(s.optString("sectionTitle", "正文"))
                                .append("  相似度 ").append(String.format("%.3f", s.optDouble("score", 0)))
                                .append("\n");
                    }
                }
                runOnUiThread(() -> {
                    loading.setText(answer);
                    loading.setTextColor(refused ? C_MUTED : C_TEXT);
                    if (sources.length() > 0) {
                        LinearLayout parent = (LinearLayout) loading.getParent().getParent();
                        TextView src = label(sources.toString().trim(), 11, C_GOLD, false, false);
                        src.setLineSpacing(dp(3), 1f);
                        src.setPadding(0, dp(8), 0, 0);
                        parent.addView(src, wrap());
                    }
                    scrollToEnd(qaScroll);
                });
            } catch (final Exception e) {
                runOnUiThread(() -> {
                    loading.setText("请求失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()));
                    loading.setTextColor(C_DANGER);
                    scrollToEnd(qaScroll);
                });
            }
        }).start();
    }

    /* ============================ 业务 Agent ============================ */

    private View agentView() {
        if (agentView == null) {
            agentView = column();
            agentScroll = new ScrollView(this);
            agentScroll.setFillViewport(true);
            agentList = column();
            agentList.setPadding(dp(16), dp(14), dp(16), dp(14));
            agentScroll.addView(agentList, new ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            agentView.addView(agentScroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            agentInput = input("", "例如：订单 SO20240101002 能退货吗");
            agentInput.setMaxLines(4);
            agentView.addView(composer(agentInput, this::sendAgent));

            addBubble(agentList, "业务 Agent 可查单据、客户、规则并办理售后。写操作会先给预览，确认后才落库。", false, C_MUTED);
        }
        return agentView;
    }

    private void sendAgent() {
        final String message = agentInput.getText().toString().trim();
        if (message.isEmpty()) {
            return;
        }
        agentInput.setText("");
        addBubble(agentList, message, true, 0);
        final TextView loading = addBubble(agentList, "Agent 正在编排工具…", false, C_FAINT);
        scrollToEnd(agentScroll);
        new Thread(() -> {
            try {
                final JSONObject data = Api.agent(message, sessionId);
                final String answer = data.optString("answer", "");
                final StringBuilder tools = new StringBuilder();
                JSONArray array = data.optJSONArray("toolCalls");
                if (array != null) {
                    for (int i = 0; i < array.length(); i++) {
                        JSONObject t = array.optJSONObject(i);
                        if (t == null) {
                            continue;
                        }
                        tools.append("工具 · ").append(t.optString("toolName", ""))
                                .append(t.optBoolean("success", false) ? "  完成  " : "  失败  ")
                                .append(t.optLong("elapsedMs", 0)).append("ms");
                        if (i < array.length() - 1) {
                            tools.append("\n");
                        }
                    }
                }
                runOnUiThread(() -> {
                    loading.setText(answer);
                    loading.setTextColor(C_TEXT);
                    if (tools.length() > 0) {
                        LinearLayout parent = (LinearLayout) loading.getParent().getParent();
                        TextView strip = label(tools.toString(), 11, C_GOLD, false, false);
                        strip.setBackground(box(C_GOLD_SOFT, 0, 10));
                        strip.setPadding(dp(10), dp(8), dp(10), dp(8));
                        LinearLayout.LayoutParams lp = wrap();
                        lp.topMargin = dp(8);
                        parent.addView(strip, lp);
                    }
                    scrollToEnd(agentScroll);
                });
            } catch (final Exception e) {
                runOnUiThread(() -> {
                    loading.setText("请求失败：" + (e.getMessage() == null ? "未知错误" : e.getMessage()));
                    loading.setTextColor(C_DANGER);
                    scrollToEnd(agentScroll);
                });
            }
        }).start();
    }

    /* ============================ 知识库 ============================ */

    private View kbView() {
        if (kbView == null) {
            kbView = column();
            kbSummary = label("正在加载…", 12, C_MUTED, false, false);
            kbSummary.setPadding(dp(20), dp(6), dp(20), dp(10));
            kbView.addView(kbSummary);

            ScrollView scroll = new ScrollView(this);
            LinearLayout body = column();
            body.setPadding(dp(16), 0, dp(16), dp(16));

            kbList = column();
            body.addView(kbList);

            body.addView(sectionTitle("命中测试"));
            LinearLayout hitCard = card();
            LinearLayout.LayoutParams hitParams = match();
            hitParams.topMargin = dp(8);
            body.addView(hitCard, hitParams);

            hitCard.addView(label("只检索不生成，用来判断是“没召回”还是“召回但排后”。", 11, C_FAINT, false, false));
            hitInput = input("", "输入一个问题，例如：退款政策是怎么规定的");
            LinearLayout.LayoutParams inputParams = match();
            inputParams.topMargin = dp(10);
            hitCard.addView(hitInput, inputParams);
            TextView hitButton = primaryButton("查 询");
            LinearLayout.LayoutParams hitBtnParams = match();
            hitBtnParams.topMargin = dp(10);
            hitCard.addView(hitButton, hitBtnParams);
            hitButton.setOnClickListener(v -> runHitTest());

            hitResult = column();
            LinearLayout.LayoutParams resultParams = match();
            resultParams.topMargin = dp(10);
            hitCard.addView(hitResult, resultParams);

            scroll.addView(body, new ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            kbView.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }
        return kbView;
    }

    private void loadDocs() {
        if (kbLoaded) {
            return;
        }
        kbLoaded = true;
        new Thread(() -> {
            try {
                final JSONArray docs = Api.docs();
                int chunks = 0;
                int ready = 0;
                for (int i = 0; i < docs.length(); i++) {
                    JSONObject d = docs.optJSONObject(i);
                    if (d == null) {
                        continue;
                    }
                    chunks += d.optInt("chunkCount", 0);
                    if ("READY".equals(d.optString("status", ""))) {
                        ready++;
                    }
                }
                final String summary = docs.length() + " 篇文档 · " + ready + " 篇可检索 · " + chunks + " 个切片";
                runOnUiThread(() -> {
                    kbSummary.setText(summary);
                    kbList.removeAllViews();
                    for (int i = 0; i < docs.length(); i++) {
                        JSONObject d = docs.optJSONObject(i);
                        if (d == null) {
                            continue;
                        }
                        LinearLayout.LayoutParams lp = match();
                        lp.bottomMargin = dp(8);
                        kbList.addView(docRow(d), lp);
                    }
                });
            } catch (final Exception e) {
                kbLoaded = false;
                runOnUiThread(() -> kbSummary.setText("加载失败：" + e.getMessage()));
            }
        }).start();
    }

    private View docRow(JSONObject doc) {
        LinearLayout box = card();
        String name = doc.optString("fileName", "未命名");
        String status = doc.optString("status", "");
        int chunkCount = doc.optInt("chunkCount", 0);
        boolean failed = "FAILED".equals(status);

        TextView title = label(name, 14, C_TEXT, true, false);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(title);

        LinearLayout meta = row();
        LinearLayout.LayoutParams metaParams = wrap();
        metaParams.topMargin = dp(6);
        TextView state = label(failed ? "解析失败" : ("READY".equals(status) ? "可检索" : status),
                11, failed ? C_DANGER : C_ACCENT, false, false);
        state.setBackground(box(failed ? 0x14B23A2E : C_ACCENT_SOFT, 0, 8));
        state.setPadding(dp(8), dp(2), dp(8), dp(2));
        meta.addView(state);
        meta.addView(label("  " + chunkCount + " 个切片", 11, C_MUTED, false, false));
        box.addView(meta, metaParams);

        String error = doc.optString("errorMessage", "");
        if (!error.isEmpty() && !"null".equals(error)) {
            TextView err = label(error, 11, C_DANGER, false, false);
            err.setLineSpacing(dp(2), 1f);
            LinearLayout.LayoutParams errParams = match();
            errParams.topMargin = dp(6);
            box.addView(err, errParams);
        }
        return box;
    }

    private void runHitTest() {
        final String question = hitInput.getText().toString().trim();
        if (question.isEmpty()) {
            Toast.makeText(this, "请输入问题", Toast.LENGTH_SHORT).show();
            return;
        }
        hitResult.removeAllViews();
        hitResult.addView(label("检索中…", 12, C_FAINT, false, false));
        new Thread(() -> {
            try {
                final JSONArray hits = Api.hitTest(question, 1L, 5);
                runOnUiThread(() -> {
                    hitResult.removeAllViews();
                    if (hits.length() == 0) {
                        hitResult.addView(label("没有召回结果，可能是知识库里没有相关内容。", 12, C_MUTED, false, false));
                        return;
                    }
                    for (int i = 0; i < hits.length(); i++) {
                        JSONObject h = hits.optJSONObject(i);
                        if (h == null) {
                            continue;
                        }
                        LinearLayout item = column();
                        item.setBackground(box(C_BG, C_LINE, 12));
                        item.setPadding(dp(10), dp(8), dp(10), dp(8));

                        item.addView(label(String.format("%.3f", h.optDouble("score", 0))
                                + "  " + h.optString("fileName", ""), 12, C_GOLD, true, false));
                        item.addView(label(h.optString("sectionTitle", "正文")
                                        + " · 语义 " + String.format("%.2f", h.optDouble("semanticScore", 0))
                                        + " / 词法 " + String.format("%.2f", h.optDouble("lexicalScore", 0)),
                                10, C_FAINT, false, false));

                        String text = h.optString("content", "");
                        if (text.length() > 70) {
                            text = text.substring(0, 70) + "…";
                        }
                        TextView preview = label(text.replaceAll("\\s+", " "), 11, C_MUTED, false, false);
                        preview.setPadding(0, dp(4), 0, 0);
                        item.addView(preview);

                        LinearLayout.LayoutParams lp = match();
                        lp.topMargin = dp(6);
                        hitResult.addView(item, lp);
                    }
                });
            } catch (final Exception e) {
                runOnUiThread(() -> {
                    hitResult.removeAllViews();
                    hitResult.addView(label("查询失败：" + e.getMessage(), 12, C_DANGER, false, false));
                });
            }
        }).start();
    }

    /* ============================ 我的 ============================ */

    private View meView() {
        if (meView == null) {
            meView = column();
            meView.setPadding(dp(16), dp(6), dp(16), dp(16));

            LinearLayout profile = card();
            profileLine = label(displayName(), 20, C_TEXT, true, true);
            profile.addView(profileLine);
            tenantLine = label("", 12, C_MUTED, false, false);
            LinearLayout.LayoutParams tp = wrap();
            tp.topMargin = dp(6);
            tenantLine.setLineSpacing(dp(3), 1f);
            profile.addView(tenantLine, tp);
            meView.addView(profile, wrap());

            meView.addView(sectionTitle("服务地址"));
            LinearLayout card = card();
            LinearLayout.LayoutParams cardParams = match();
            cardParams.topMargin = dp(8);
            meView.addView(card, cardParams);
            card.addView(label("App 通过该地址访问后端，改完保存后重新登录生效。", 11, C_FAINT, false, false));
            serverInput = input(Api.baseUrl, "http://106.55.27.83");
            serverInput.setSingleLine(true);
            LinearLayout.LayoutParams sp = match();
            sp.topMargin = dp(10);
            card.addView(serverInput, sp);
            TextView save = primaryButton("保存地址");
            LinearLayout.LayoutParams saveParams = match();
            saveParams.topMargin = dp(10);
            card.addView(save, saveParams);
            save.setOnClickListener(v -> {
                String base = serverInput.getText().toString().trim();
                if (base.isEmpty()) {
                    return;
                }
                prefs.edit().putString("base", base).apply();
                Api.baseUrl = base;
                Toast.makeText(this, "已保存，下次请求使用新地址", Toast.LENGTH_SHORT).show();
            });

            TextView logout = label("退出登录", 14, C_DANGER, true, false);
            logout.setGravity(Gravity.CENTER);
            logout.setBackground(rippleDrawable(0x00FFFFFF, 0x33B23A2E, 14, 0x22B23A2E));
            logout.setClickable(true);
            logout.setFocusable(true);
            logout.setPadding(0, dp(14), 0, dp(14));
            LinearLayout.LayoutParams lo = match();
            lo.topMargin = dp(20);
            meView.addView(logout, lo);
            logout.setOnClickListener(v -> {
                prefs.edit().remove("token").apply();
                Api.token = null;
                currentTab = -1;
                showLogin();
            });

            TextView foot = label("ai-kb-agent · Android 原生客户端 v1.0\n不加载网页，全部为系统原生控件", 10, C_FAINT, false, false);
            foot.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams fp = match();
            fp.topMargin = dp(18);
            meView.addView(foot, fp);
        }
        reloadProfile();
        return meView;
    }

    private void reloadProfile() {
        if (profileLine == null) {
            return;
        }
        profileLine.setText(displayName());
        String tenant = prefs.getString("tenant", "");
        String role = prefs.getString("role", "");
        tenantLine.setText("租户 " + (tenant.isEmpty() ? "-" : tenant)
                + " · 角色 " + (role.isEmpty() ? "-" : role)
                + "\n" + Api.baseUrl);
    }

    private String displayName() {
        String display = prefs.getString("displayName", "");
        if (display == null || display.isEmpty() || "null".equals(display)) {
            display = prefs.getString("username", "admin");
        }
        return display;
    }

    /* ============================ 通用 UI 组件 ============================ */

    private LinearLayout composer(EditText input, Runnable action) {
        LinearLayout bar = row();
        bar.setPadding(dp(12), dp(10), dp(12), dp(14));
        bar.setBackgroundColor(C_BG);
        bar.addView(input, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView send = label("发送", 14, C_WHITE, true, false);
        send.setGravity(Gravity.CENTER);
        send.setBackground(rippleDrawable(C_ACCENT, 0, 14, 0x40FFFFFF));
        send.setElevation(dp(2));
        send.setClickable(true);
        send.setFocusable(true);
        send.setPadding(dp(20), dp(12), dp(20), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(10);
        bar.addView(send, lp);
        send.setOnClickListener(v -> action.run());
        return bar;
    }

    private TextView addBubble(LinearLayout container, String text, boolean mine, int color) {
        LinearLayout wrapper = row();
        wrapper.setGravity(mine ? Gravity.END : Gravity.START);

        TextView bubble = label(text, 14, color == 0 ? C_TEXT : color, false, false);
        bubble.setLineSpacing(dp(4), 1f);
        bubble.setBackground(box(mine ? C_ACCENT_SOFT : C_PANEL, mine ? 0 : C_LINE, 16));
        bubble.setPadding(dp(14), dp(11), dp(14), dp(11));
        bubble.setTextIsSelectable(true);
        bubble.setMaxWidth((int) (getResources().getDisplayMetrics().widthPixels * 0.80f));

        wrapper.addView(bubble, wrap());
        LinearLayout.LayoutParams lp = match();
        lp.bottomMargin = dp(10);
        container.addView(wrapper, lp);
        return bubble;
    }

    private void scrollToEnd(final ScrollView scroll) {
        if (scroll == null) {
            return;
        }
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private TextView sectionTitle(String text) {
        TextView view = label(text, 13, C_TEXT, true, true);
        view.setLetterSpacing(0.04f);
        LinearLayout.LayoutParams lp = wrap();
        lp.topMargin = dp(18);
        lp.bottomMargin = dp(2);
        view.setLayoutParams(lp);
        return view;
    }

    private TextView fieldLabel(String text) {
        TextView view = label(text, 11, C_GOLD, true, false);
        view.setLetterSpacing(0.10f);
        LinearLayout.LayoutParams lp = wrap();
        lp.topMargin = dp(14);
        lp.bottomMargin = dp(6);
        view.setLayoutParams(lp);
        return view;
    }

    private EditText input(String value, String hint) {
        EditText edit = new EditText(this);
        edit.setText(value);
        edit.setHint(hint);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        edit.setTextColor(C_TEXT);
        edit.setHintTextColor(C_FAINT);
        edit.setBackground(box(C_BG, C_LINE, 12));
        edit.setPadding(dp(12), dp(10), dp(12), dp(10));
        return edit;
    }

    private TextView primaryButton(String text) {
        TextView button = label(text, 15, C_WHITE, true, false);
        button.setGravity(Gravity.CENTER);
        button.setBackground(rippleDrawable(C_ACCENT, 0, 14, 0x40FFFFFF));
        button.setElevation(dp(2));
        button.setClickable(true);
        button.setFocusable(true);
        button.setPadding(0, dp(14), 0, dp(14));
        return button;
    }

    private LinearLayout card() {
        LinearLayout card = column();
        card.setBackground(box(C_PANEL, C_LINE, 18));
        card.setElevation(dp(1));
        card.setPadding(dp(16), dp(16), dp(16), dp(18));
        return card;
    }

    /**
     * 原生涟漪反馈：底色 + 圆角遮罩，按下时由系统绘制 RippleDrawable，和 Material 控件一致。
     */
    private Drawable rippleDrawable(int fill, int stroke, float radiusDp, int rippleColor) {
        GradientDrawable content = box(fill, stroke, radiusDp);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(radiusDp));
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    private TextView label(String text, float size, int color, boolean bold, boolean serif) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(color);
        Typeface base = serif ? Typeface.create("serif", Typeface.NORMAL)
                : Typeface.create("sans-serif", Typeface.NORMAL);
        view.setTypeface(bold ? Typeface.create(base, Typeface.BOLD) : base);
        return view;
    }

    private Typeface serifBold() {
        return Typeface.create(Typeface.create("serif", Typeface.NORMAL), Typeface.BOLD);
    }

    private Typeface sans() {
        return Typeface.create("sans-serif", Typeface.NORMAL);
    }

    private GradientDrawable box(int fill, int stroke, float radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        if (stroke != 0) {
            drawable.setStroke(dp(1), stroke);
        }
        return drawable;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams match() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
