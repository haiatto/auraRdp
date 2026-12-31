package dev.aurardp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class MainActivity extends Activity implements Session.Listener {
    private static final int BG=0xff0a111b, PANEL=0xff121f2d, FIELD=0xff091520,
            LINE=0xff2c4357, MINT=0xff72e3cb, WHITE=0xffedf5ff, MUTED=0xffadc1d4, WARN=0xffffb1a1;
    private static final int MATCH=-1, WRAP=-2;
    private static final int[][] SIZES={{1600,900},{1920,1080},{2560,1440},{3440,1440},{3840,2160}};
    private static final String[] VIDEO={"互換  ·  AVC なし","AVC420 のみ  ·  8.1","文字優先  ·  AVC444"};
    private static final String[] NETWORK={"高速 LAN","回線に合わせる","通信量を節約"};
    private SharedPreferences prefs;
    private FrameLayout root;
    private ScrollView login;
    private EditText port,user,password;
    private AutoCompleteTextView host;
    private ConnectionBook book;
    private String loadedName="";
    private Button profiles;
    private PcDiscovery discovery;
    private AlertDialog pcDialog;
    private TextView hint,status;
    private CheckBox audio,jis,microsoft,remember,gpuStream;
    private View probePanel;
    private boolean streamActive;
    private int lastProbe;
    private final byte[] probeBytes=new byte[48*30];
    private final int[] probeColors=new int[48*30];
    private Button forget;
    private PasswordStore passwords;
    private String activeId;
    private Button capture,connect,size,sessionSize,traffic;
    private FrameLayout viewport;
    private SessionTraffic baseline;
    private AlertDialog trafficDialog;
    private WindowSize lastLayout;
    private long layoutSent;
    private boolean automatic;
    private static final String[] EFFECTS={"壁紙","ドラッグ中に内容を表示","メニューのアニメーション","テーマ","文字を滑らかに表示"};
    private static final int[] DEPTHS={32,24,16};
    private static final int[] SCALES={100,125,150,175,200,225,250,300};
    private int resolution,video,network,depth,effects,scale,lastScale;
    private boolean persistent;
    private Button mode,connection,dpi,sessionDpi;
    private int previousPictures;
    private DesktopView desktop;
    private View sessionBar, sessionTools;
    private Session session;
    private AlertDialog popup;
    private final int[] stats = new int[13];
    private int lastFrames;
    private long sampleTime;
    private boolean ready;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v,i) -> {
            Insets b = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() |
                    WindowInsets.Type.ime());
            v.setPadding(b.left,b.top,b.right,b.bottom);
            return i;
        });
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0,this::back);
        prefs = getSharedPreferences("last",MODE_PRIVATE);
        passwords = new PasswordStore(this);
        book = new ConnectionBook(getSharedPreferences("connections_v1",MODE_PRIVATE));
        buildLogin();
        root.addView(login);
        if (state==null && TrialReconnect.requested(this,host.getText().toString().trim())
                && "3389".equals(port.getText().toString()) && remember.isChecked()
                && passwords.has(activeId) && password.length()==0) {
            begin(true);
        }
    }
    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private LinearLayout stack(boolean row) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        l.setGravity(row ? Gravity.CENTER_VERTICAL : Gravity.CENTER_HORIZONTAL);
        return l;
    }
    private GradientDrawable box(int color,int radius,int border) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(radius));
        if (border != 0) d.setStroke(dp(1),border);
        return d;
    }
    private TextView label(String value,int size,int color) {
        TextView t = new TextView(this);
        t.setText(value); t.setTextColor(color); t.setTextSize(size);
        return t;
    }
    private Button button(String caption, boolean primary, Runnable action) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(caption); b.setTextSize(15); b.setMinWidth(dp(52)); b.setMinimumWidth(dp(52));
        b.setPadding(dp(15),0,dp(15),0);
        b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48));
        b.setTextColor(primary ? FIELD : WHITE);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3372e3cb),
                box(primary ? MINT : PANEL,12,primary ? 0 : LINE),null));
        b.setOnFocusChangeListener((v,f) -> v.setAlpha(f ? 0.72f : 1f));
        b.setOnClickListener(v -> action.run());
        return b;
    }
    private void add(LinearLayout column, View child, int space) {
        var p = new LinearLayout.LayoutParams(MATCH,WRAP);
        p.topMargin=dp(space);
        column.addView(child,p);
    }
    private void item(LinearLayout row, View v, int width, int gap) {
        var p = new LinearLayout.LayoutParams(width > 0 ? dp(width) : width, WRAP, width==0 ? 1 : 0);
        p.setMarginStart(dp(gap));
        row.addView(v,p);
    }
    private EditText field(LinearLayout column,String title,String example,String content,int type) {
        return field(new EditText(this),column,title,example,content,type);
    }
    private <T extends EditText> T field(T e,LinearLayout column,String title,String example,String content,int type) {
        TextView text = label(title,14,MUTED);
        add(column,text,12);
        e.setId(View.generateViewId()); text.setLabelFor(e.getId());
        e.setSingleLine(); e.setTextSize(17); e.setInputType(type);
        e.setHint(example); e.setHintTextColor(0xff758b9e); e.setTextColor(WHITE);
        e.setPadding(dp(14),dp(11),dp(14),dp(11)); e.setMinHeight(dp(52));
        e.setBackground(box(FIELD,11,LINE));
        e.setOnFocusChangeListener((v,f)->v.setBackground(box(FIELD,11,f ? MINT : LINE)));
        e.setText(content);
        add(column,e,5);
        return e;
    }
    private CheckBox toggle(String text, boolean initial) {
        CheckBox c = new CheckBox(this);
        c.setText(text); c.setChecked(initial); c.setTextColor(WHITE);
        c.setMinHeight(dp(48)); c.setTextSize(15);
        return c;
    }
    private String dimensions() {
        if (automatic) return "ウィンドウに合わせる";
        int[] d = SIZES[resolution];
        return d[0]+" × "+d[1];
    }
    private void chooseSize() {
        String[] labels=new String[SIZES.length+1];
        labels[0]="ウィンドウに合わせる";
        for(int i=0;i<SIZES.length;i++) labels[i+1]=SIZES[i][0]+" × "+SIZES[i][1];
        new AlertDialog.Builder(this).setTitle("Windows の解像度")
                .setNeutralButton("表示倍率　"+scale+"%",(d,i)->chooseScale())
                .setSingleChoiceItems(labels,automatic ? 0 : resolution+1,(d,i)->{
                    automatic=i==0;
                    if (!automatic) resolution=i-1;
                    prefs.edit().putBoolean("automatic",automatic).putInt("size",resolution).apply();
                    size.setText(dimensions());
                    d.dismiss();
                    if (session!=null && desktop!=null) {
                        desktop.requestFocus();
                        lastLayout=null;
                        sessionSize.setText(automatic ? "自動解像度" : dimensions());
                        queueLayout();
                        if (stats[6]==0) Toast.makeText(this,
                                "解像度変更を待機中です。非対応の場合は画面を拡縮します。",Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }
    private String codecLabel() {
        return switch(stats[3]) {
            case 11 -> "AVC420";
            case 14 -> "AVC444";
            case 15 -> "AVC444v2";
            case 1 -> "RDPGFX";
            default -> stats[2]==0 ? "描画待ち" : "RDP";
        };
    }
    private String scaleLabel() { return "表示倍率　"+scale+"%"; }
    private void chooseScale() {
        String[] labels=new String[SCALES.length];
        int selected=0;
        for (int i=0;i<SCALES.length;i++) {
            labels[i]=SCALES[i]+"%"+(i==0 ? "　等倍" : "");
            if (scale==SCALES[i]) selected=i;
        }
        new AlertDialog.Builder(this).setTitle("Windows の表示倍率")
                .setCustomTitle(scaleTitle())
                .setSingleChoiceItems(labels,selected,(d,i)->{
                    scale=SCALES[i];
                    prefs.edit().putInt("dpi",scale).apply();
                    dpi.setText(scaleLabel());
                    d.dismiss();
                    if (session!=null && desktop!=null) {
                        sessionDpi.setText(scaleLabel());
                        desktop.requestFocus();
                        queueLayout();
                        Toast.makeText(this,stats[6]==0 ? "次の接続時に倍率を指定します。" :
                                "Windows 側で反映されない場合は再接続してください。",Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }
    private View scaleTitle() {
        LinearLayout title=stack(false);
        title.setPadding(dp(24),dp(18),dp(24),dp(10));
        add(title,label("Windows の表示倍率",19,WHITE),0);
        add(title,label("文字やアイコンの大きさを指定します。ウィンドウに合わせる場合、解像度は表示領域のピクセル数に合わせます。",14,MUTED),6);
        return title;
    }
    private static int defaults(int profile) { return profile==2 ? 0 : 31; }
    private void updateQuality() {
        connection.setText(getString(R.string.quality,NETWORK[network],Integer.toString(depth),effects!=defaults(network) ? "（調整済）" : ""));
        mode.setEnabled(depth==32);
        mode.setText(depth==32 ? VIDEO[video] : "従来の RDP · AVC なし");
        mode.setAlpha(depth==32 ? 1f : .65f);
        if (depth!=32) gpuStream.setChecked(false);
        gpuStream.setEnabled(depth==32);
        gpuStream.setText(depth==32 ? "GPU 映像転送（実験機能）" : "GPU 映像転送（実験機能・32 bit が必要）");
    }
    private RadioGroup choices(String[] labels,int selected) {
        RadioGroup group=new RadioGroup(this);
        for (int i=0;i<labels.length;i++) {
            RadioButton option=new RadioButton(this);
            option.setId(View.generateViewId());
            option.setText(labels[i]);
            option.setTextColor(WHITE);
            option.setMinHeight(dp(48));
            group.addView(option,MATCH,WRAP);
            if (i==selected) group.check(option.getId());
        }
        return group;
    }
    private static int selected(RadioGroup group) {
        return group.indexOfChild(group.findViewById(group.getCheckedRadioButtonId()));
    }
    private void chooseQuality() {
        ScrollView scroll=new ScrollView(this);
        LinearLayout box=stack(false);
        scroll.addView(box);
        box.setPadding(dp(22),dp(10),dp(22),dp(12));
        add(box,label("回線を選ぶと表示効果を初期化します。色数・解像度・倍率は維持します。",14,MUTED),0);
        RadioGroup profiles=choices(NETWORK,network);
        add(box,profiles,6);
        add(box,label("自動判定では Windows に回線の測定を依頼します。解像度や色数は変えません。",14,MUTED),4);
        add(box,label("色数",16,MINT),12);
        RadioGroup colors=choices(new String[]{"32 bit　標準 · H.264 対応","24 bit　約 1,677 万色","16 bit　65,536 色"},
                depth==16 ? 2 : depth==24 ? 1 : 0);
        add(box,colors,4);
        add(box,label("16 / 24 bit では H.264 が無効になります。画面の動きによっては通信量が増えます。",14,MUTED),4);
        add(box,label("画像キャッシュ",16,MINT),16);
        CheckBox cache=toggle("次回の接続でも画像を再利用する",persistent);
        add(box,cache,4);
        add(box,label("32 bit の RDPGFX で有効です。画面の一部がこのアプリ専用の端末内キャッシュに残ります。オフにしても保存分は残ります。",14,MUTED),2);
        add(box,button("全接続先の画像キャッシュを消去",false,()->new AlertDialog.Builder(this)
                .setTitle("全接続先の画像キャッシュを消去しますか？")
                .setNegativeButton("キャンセル",null).setPositiveButton("消去",(d,i)->{
                    boolean done=new BitmapStore(getCacheDir()).clear();
                    Toast.makeText(this,done ? "画像キャッシュを消去しました" : "消去できないファイルがあります",Toast.LENGTH_SHORT).show();
                }).show()),8);
        add(box,label("表示効果",16,MINT),16);
        CheckBox[] switches=new CheckBox[EFFECTS.length];
        for (int i=0;i<switches.length;i++) {
            switches[i]=toggle(EFFECTS[i],(effects & (1<<i))!=0);
            add(box,switches[i],0);
        }
        add(box,label("実際の色数や効果は接続先の設定にもよります。",14,MUTED),6);
        profiles.setOnCheckedChangeListener((g,id)->{
            int mask=defaults(selected(g));
            for (int i=0;i<switches.length;i++) switches[i].setChecked((mask & (1<<i))!=0);
        });
        new AlertDialog.Builder(this).setTitle("通信量と画質").setView(scroll)
                .setNegativeButton("キャンセル",null)
                .setPositiveButton("適用",(d,which)->{
                    network=selected(profiles);
                    depth=DEPTHS[selected(colors)];
                    effects=0;
                    for (int i=0;i<switches.length;i++) if (switches[i].isChecked()) effects|=1<<i;
                    persistent=cache.isChecked();
                    prefs.edit().putInt("network",network).putInt("depth",depth).putInt("effects",effects)
                            .putBoolean("cache",persistent).apply();
                    updateQuality();
                }).show();
    }
    private void buildLogin() {
        resolution = prefs.getInt("size",1);
        automatic = prefs.getBoolean("automatic",true);
        // Offer modern RDPGFX to Windows by default. Preserve the user's last selection.
        video = prefs.getInt("video",2);
        network = prefs.getInt("network",1);
        persistent = prefs.getBoolean("cache",false);
        depth = prefs.getInt("depth",32);
        scale = prefs.getInt("dpi",100);
        effects = prefs.getInt("effects",defaults(network));
        login = new ScrollView(this);
        login.setFillViewport(true);
        LinearLayout wrap = stack(false);
        wrap.setGravity(Gravity.CENTER);
        wrap.setPadding(dp(16),dp(22),dp(16),dp(22));
        login.addView(wrap,new ScrollView.LayoutParams(MATCH,WRAP));
        LinearLayout pane = stack(false);
        wrap.addView(pane,MATCH,WRAP);
        wrap.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            int w=Math.min(dp(660),Math.max(1,r-l-dp(32)));
            if (pane.getLayoutParams().width!=w) {
                var p=pane.getLayoutParams(); p.width=w; pane.setLayoutParams(p);
            }
        });
        LinearLayout brand=stack(true);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.mark);
        brand.addView(icon,dp(48),dp(48));
        TextView title=label("Aura RDP",27,WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        item(brand,title,0,12);
        item(brand,label("ANDROID  XR",12,MINT),WRAP,4);
        add(pane,brand,0);
        LinearLayout card=stack(false);
        card.setBackground(box(PANEL,22,LINE));
        card.setPadding(dp(21),dp(19),dp(21),dp(19));
        add(pane,card,16);
        add(card,label("Windows に接続",21,WHITE),0);
        LinearLayout shortcuts=stack(true);
        profiles=button("",false,this::chooseProfile);
        item(shortcuts,profiles,0,0);
        item(shortcuts,button("設定を保存",false,this::saveProfile),0,6);
        item(shortcuts,button("PC 候補",false,this::suggestPcs),0,6);
        add(card,shortcuts,10);
        LinearLayout row=stack(true), left=stack(false), right=stack(false);
        item(row,left,0,0); item(row,right,92,12); add(card,row,0);
        int plain=InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        host=field(new AutoCompleteTextView(this),left,"PC 名または IP アドレス","192.168.1.10",prefs.getString("host",""),plain);
        host.setThreshold(1);
        host.setOnItemClickListener((parent,v,i,id)->selectPc((ConnectionBook.Pc)parent.getItemAtPosition(i)));
        refreshBook();
        port=field(right,"ポート","3389",prefs.getString("port","3389"),InputType.TYPE_CLASS_NUMBER);
        user=field(card,"ユーザー名","ユーザー名 または ドメイン\\ユーザー名",prefs.getString("user",""),plain);
        microsoft=toggle("Microsoft アカウントで接続",prefs.getBoolean("microsoft",false));
        microsoft.setOnCheckedChangeListener((button,checked)->{
            if (gpuStream!=null) gpuStream.setChecked(false);
            user.setError(null);
            updateAccountHint();
            refreshSaved();
        });
        updateAccountHint();
        add(card,microsoft,0);
        password=field(card,"パスワード","Windows のパスワード（PIN は使用不可）","",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setSaveEnabled(false);
        password.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        password.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        password.setOnEditorActionListener((v,a,e)->{
            if (a!=EditorInfo.IME_ACTION_GO) return false;
            begin(); return true;
        });
        LinearLayout saving=stack(true);
        remember=toggle("この端末にパスワードを保存",false);
        remember.setOnCheckedChangeListener((b,enabled)->updatePasswordHint());
        item(saving,remember,0,0);
        forget=button("保存分を削除",false,this::forgetSaved);
        item(saving,forget,WRAP,6);
        add(card,saving,2);
        android.text.TextWatcher changed=new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) {}
            @Override public void afterTextChanged(android.text.Editable text) {
                if (gpuStream!=null) gpuStream.setChecked(false);
                refreshSaved();
            }
        };
        host.addTextChangedListener(changed);
        user.addTextChangedListener(changed);
        port.addTextChangedListener(changed);
        refreshSaved();
        LinearLayout settings=stack(true);
        size=button(dimensions(),false,this::chooseSize);
        mode=button(VIDEO[video],false,()->{});
        mode.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("映像形式の希望")
                .setSingleChoiceItems(new String[]{
                        "互換　AVC なし\n映像が乱れる場合に",
                        "AVC420 のみ　RDPGFX 8.1\n一部の Windows では AVC が無効になります",
                        "文字優先　AVC444 / 420（推奨）\n色付きの文字を鮮明に。形式は接続先が選びます"
                },video,(d,i)->{ video=i; mode.setText(VIDEO[i]); d.dismiss(); }).show());
        item(settings,size,0,0); item(settings,mode,0,10);
        add(card,settings,18);
        LinearLayout quality=stack(true);
        dpi=button(scaleLabel(),false,this::chooseScale);
        connection=button("",false,this::chooseQuality);
        gpuStream=toggle("",prefs.getBoolean("gpuStream",false));
        gpuStream.setSaveEnabled(false);
        updateQuality();
        item(quality,dpi,0,0); item(quality,connection,0,10);
        add(card,quality,8);
        LinearLayout toggles=stack(true);
        jis=toggle("日本語配列（JIS）",prefs.getBoolean("jis",true));
        audio=toggle("音声を再生",prefs.getBoolean("audio",true));
        item(toggles,jis,0,0); item(toggles,audio,0,10);
        add(card,toggles,5);
        add(card,gpuStream,0);
        add(card,label("接続後、Windows の Aura RDP Companion で開始します。動く部分を H.264 で送り、静止部分は標準 RDP で表示します。",14,MUTED),0);
        connect=button("接続する",true,this::begin);
        connect.setTextSize(17); connect.setMinHeight(dp(54));
        add(card,connect,8);
        hint=label("NLA 認証を使用します。保存を選ぶと、接続成功後に端末内で暗号化して保存します。",14,MUTED);
        add(card,hint,12);
        Button about=button("オープンソース ライセンス",false,this::licenses);
        var p = new LinearLayout.LayoutParams(WRAP,WRAP);
        p.topMargin=dp(12); pane.addView(about,p);
    }
    private void refreshBook() {
        profiles.setText(getString(R.string.saved_count,book.profiles().size()));
        host.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_dropdown_item_1line,book.suggestions()));
    }
    private void selectPc(ConnectionBook.Pc pc) {
        loadedName="";
        password.getText().clear();
        remember.setChecked(false);
        host.setText(pc.host(),false);
        host.setSelection(host.length());
        String digits=Integer.toString(pc.port());
        port.setText(digits);
        host.setError(null);
        port.setError(null);
        refreshSaved();
    }
    private void suggestPcs() {
        var candidates=book.suggestions();
        int saved=candidates.size();
        var vpn=TailscaleCandidates.current(this);
        if(vpn!=null) for(var ip:vpn.addresses) {
            var pc=new ConnectionBook.Pc("",ip.getHostAddress(),3389);
            if(candidates.stream().noneMatch(item->item.key().equals(pc.key()))) candidates.add(pc);
        }
        var rows=new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1);
        Runnable refresh=()->{
            rows.setNotifyOnChange(false);
            rows.clear();
            for(int i=0;i<candidates.size();i++)
                rows.add((i<saved ? "" : "Tailscale  ·  ")+candidates.get(i));
            rows.notifyDataSetChanged();
        };
        refresh.run();
        var dialog=new AlertDialog.Builder(this).setTitle("PC 候補")
                .setNegativeButton("閉じる",null)
                .setPositiveButton("LAN で検索",(d,i)->{
                    discovery=new PcDiscovery(this,this::selectPc);
                    discovery.start();
                });
        if (candidates.isEmpty()) dialog.setMessage(vpn!=null ?
                "Tailscale の個別の端末情報がありません。PC 名または IP を入力してください。" :
                "保存した設定と接続履歴がここに表示されます。LAN では RDP サービスを公開している PC を検索します。");
        else dialog.setAdapter(rows,(d,i)->selectPc(candidates.get(i)));
        if (saved>0) dialog.setNeutralButton("履歴を消去",(d,i)->new AlertDialog.Builder(this)
                    .setTitle("PC 候補の履歴を消去しますか？")
                    .setMessage("保存した設定とパスワードは残ります。")
                    .setNegativeButton("キャンセル",null)
                    .setPositiveButton("消去",(a,b)->{ book.clearRecent(); refreshBook(); }).show());
        if(candidates.size()>saved) dialog.setTitle("PC 候補  ·  Tailscale は RDP 未確認");
        AlertDialog shown=dialog.create();
        pcDialog=shown;
        shown.setOnDismissListener(d->{
            if(vpn!=null) vpn.stop();
            if(pcDialog==shown) pcDialog=null;
        });
        shown.show();
        if(vpn!=null && candidates.size()>saved) vpn.resolve((address,name)->runOnUiThread(()->{
            if(!shown.isShowing() || pcDialog!=shown) return;
            for(int i=saved;i<candidates.size();i++) {
                if(!candidates.get(i).host().equals(address)) continue;
                candidates.set(i,new ConnectionBook.Pc(name,address,3389));
                refresh.run();
                break;
            }
        }));
    }
    private void chooseProfile() {
        var saved=book.profiles();
        if (saved.isEmpty()) {
            Toast.makeText(this,"接続先を入力して「設定を保存」を選んでください。",Toast.LENGTH_LONG).show();
            return;
        }
        ScrollView scroll=new ScrollView(this);
        LinearLayout list=stack(false);
        list.setPadding(dp(16),dp(4),dp(16),dp(16));
        scroll.addView(list);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("接続設定")
                .setView(scroll).setNegativeButton("閉じる",null).create();
        saved.forEach((name,p)->{
            LinearLayout row=stack(true);
            Button load=button(name+"\n"+p.host()+"  ·  "+p.user(),false,()->{
                dialog.dismiss();
                selectPc(new ConnectionBook.Pc(name,p.host(),p.port()));
                loadedName=name;
                user.setText(p.user());
                user.setError(null);
                microsoft.setChecked(p.microsoft());
                jis.setChecked(p.jis()); audio.setChecked(p.audio());
                automatic=p.automatic(); resolution=p.size(); scale=p.scale();
                video=p.video(); network=p.network(); depth=p.depth(); effects=p.effects(); persistent=p.cache();
                gpuStream.setChecked(p.gpuStream());
                size.setText(dimensions()); dpi.setText(scaleLabel());
                updateQuality(); refreshSaved();
                password.requestFocus();
            });
            load.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
            item(row,load,0,0);
            item(row,button("削除",false,()->new AlertDialog.Builder(this)
                    .setTitle("「"+name+"」を削除しますか？")
                    .setMessage("保存済みのパスワードと PC 候補の履歴は残ります。")
                    .setNegativeButton("キャンセル",null)
                    .setPositiveButton("削除",(d,i)->{
                        book.delete(name);
                        if (name.equals(loadedName)) loadedName="";
                        refreshBook();
                        dialog.dismiss();
                    }).show()),WRAP,6);
            add(list,row,8);
        });
        dialog.show();
    }
    private void saveProfile() {
        String address=host.getText().toString().trim();
        int number;
        try { number=Integer.parseInt(port.getText().toString()); } catch(NumberFormatException e){ number=0; }
        if (address.isEmpty() || address.matches(".*[\\s/\\\\].*")) { host.setError("PC 名または IP アドレスを入力"); return; }
        if (number<1 || number>65535) { port.setError("1〜65535"); return; }
        var entry=new ConnectionBook.Profile(address,number,user.getText().toString().trim(),microsoft.isChecked(),
                jis.isChecked(),audio.isChecked(),automatic,resolution,scale,video,network,depth,effects,persistent,gpuStream.isChecked());
        LinearLayout form=stack(false);
        form.setPadding(dp(22),0,dp(22),dp(12));
        EditText name=field(form,"設定名","自宅の PC",loadedName.isEmpty() ? address : loadedName,InputType.TYPE_CLASS_TEXT);
        name.selectAll();
        add(form,label("パスワードの保存は接続時に別途選べます。",14,MUTED),8);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("接続設定を保存").setView(form)
                .setNegativeButton("キャンセル",null).setPositiveButton("保存",null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String key=name.getText().toString().trim();
            if (key.isEmpty()) { name.setError("設定名を入力"); return; }
            Runnable save=()->{
                book.save(key,entry); loadedName=key; refreshBook(); dialog.dismiss();
                Toast.makeText(this,"接続設定を保存しました",Toast.LENGTH_SHORT).show();
            };
            if (!book.profiles().containsKey(key)) save.run();
            else new AlertDialog.Builder(this).setTitle("「"+key+"」を上書きしますか？")
                    .setNegativeButton("キャンセル",null).setPositiveButton("上書き",(d,i)->save.run()).show();
        });
    }
    private void refreshSaved() {
        String id=null;
        try {
            LoginName name=LoginName.parse(user.getText().toString(),microsoft.isChecked());
            int number=Integer.parseInt(port.getText().toString().trim());
            id=PasswordStore.id(host.getText().toString(),number,name.domain(),name.user());
        } catch (IllegalArgumentException ignored) { /* incomplete form */ }
        boolean saved=passwords.has(id);
        if (saved || passwords.has(activeId)) remember.setChecked(saved);
        activeId=id;
        forget.setVisibility(passwords.any() ? View.VISIBLE : View.GONE);
        updatePasswordHint();
    }
    private void updatePasswordHint() {
        boolean saved=passwords.has(activeId);
        remember.setText(saved ? "保存済みのパスワードを使用" : "この端末にパスワードを保存");
        password.setHint(saved && remember.isChecked() ?
                "保存済み · 空欄で接続、入力で更新" : "Windows のパスワード（PIN は使用不可）");
        password.setError(null);
    }
    private void forgetSaved() {
        String id=activeId;
        AlertDialog.Builder b=new AlertDialog.Builder(this).setTitle("保存したパスワードを削除")
                .setNegativeButton("キャンセル",null)
                .setNeutralButton("すべて削除",(d,i)->new AlertDialog.Builder(this)
                        .setTitle("全接続先のパスワードを削除しますか？")
                        .setNegativeButton("キャンセル",null)
                        .setPositiveButton("削除",(dialog,which)->{
                            passwords.removeAll(); remember.setChecked(false); refreshSaved();
                        }).show());
        if (passwords.has(id)) b.setPositiveButton("この接続だけ削除",(d,i)->{
            passwords.remove(id); remember.setChecked(false); refreshSaved();
        });
        b.show();
    }
    private void updateAccountHint() {
        user.setHint(microsoft.isChecked() ? "Microsoft アカウントのメールアドレス" :
                "ユーザー名 または ドメイン\\ユーザー名");
    }
    private void licenses() {
        String[] names={"Aura RDP (MIT)","FreeRDP 3.35.0","OpenSSL 3.5.10","cJSON 1.7.19","uriparser 1.0.2"};
        new AlertDialog.Builder(this).setTitle("ライセンス").setItems(names,(d,i)->{
            String file=i==0 ? "AuraRDP" : names[i].split(" ")[0];
            try(var in=getAssets().open("licenses/"+file+".txt")){
                java.io.ByteArrayOutputStream content = new java.io.ByteArrayOutputStream();
                byte[] block = new byte[4096];
                for (int count; (count = in.read(block)) >= 0;) content.write(block,0,count);
                String value=content.toString(StandardCharsets.UTF_8.name());
                if (file.equals("FreeRDP")) value="Android の AVC デコーダー選択と初期化、RDPGFX の通信量計測と確認応答の処理を変更しています。\n\n"+value;
                new AlertDialog.Builder(this).setTitle(names[i]).setMessage(value).setPositiveButton("閉じる",null).show();
            } catch(IOException ex) { hint.setText(ex.getMessage()); }
        }).show();
    }

    private void begin() { begin(false); }
    private void begin(boolean diagnostic) {
        if (session!=null) return;
        String address=host.getText().toString().trim();
        String loginName=user.getText().toString().trim();
        int number;
        try { number=Integer.parseInt(port.getText().toString()); } catch(NumberFormatException e){ number=0; }
        if (address.isEmpty() || address.matches(".*[\\s/\\\\].*")) { host.setError("PC 名または IP アドレスを入力"); return; }
        if (number<1 || number>65535) { port.setError("1〜65535"); return; }
        LoginName identity;
        try {
            identity=LoginName.parse(loginName,microsoft.isChecked());
        } catch (IllegalArgumentException invalid) {
            user.requestFocus();
            user.setError(invalid.getMessage());
            return;
        }
        boolean saving=remember.isChecked();
        String id=PasswordStore.id(address,number,identity.domain(),identity.user());
        if (password.length()==0 && !(saving && passwords.has(id))) {
            password.setError("パスワードを入力"); return;
        }
        int[] res=SIZES[resolution];
        Session.Options o=new Session.Options(address,number,identity.user(),identity.domain(),res[0],res[1],
                video,jis.isChecked(),audio.isChecked(),network,depth,effects,scale,
                persistent && depth==32 ? new BitmapStore(getCacheDir()) : null);
        session=new Session(o,this);
        session.gpuStream=depth==32 && (diagnostic || gpuStream.isChecked());
        prefs.edit().putString("host",address).putString("user",loginName).putString("port",""+number)
             .putBoolean("microsoft",microsoft.isChecked())
             .putBoolean("gpuStream",gpuStream.isChecked())
             .putBoolean("jis",o.jis()).putBoolean("audio",o.audio()).putInt("size",resolution).putInt("video",video)
             .putBoolean("automatic",automatic).putInt("dpi",scale).putInt("network",network)
             .putInt("depth",depth).putInt("effects",effects).putBoolean("cache",persistent).apply();
        char[] secret=new char[password.length()];
        password.getText().getChars(0,secret.length,secret,0);
        password.getText().clear();
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(password.getWindowToken(),0);
        showDesktop();
        session.start(getFilesDir().getAbsolutePath(),secret,saving ? passwords : null);
    }
    private void showDesktop() {
        baseline=SessionTraffic.now();
        lastLayout=null;
        layoutSent=0;
        lastScale=scale;
        previousPictures=-1;
        root.removeAllViews();
        LinearLayout column=stack(false);
        root.addView(column);
        LinearLayout bar=stack(true);
        sessionBar=bar;
        bar.setPadding(dp(10),dp(6),dp(10),dp(6));
        status=label("接続中  ·  "+session.options.host(),14,MINT);
        status.setLines(2);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        status.setOnClickListener(v->{ if (ready) chooseSize(); });
        status.setTooltipText("Windows の解像度を変更");
        item(bar,status,0,0);
        traffic=button("通信量",false,this::showTraffic);
        traffic.setTextSize(14);
        traffic.setPadding(dp(4),0,dp(4),0);
        item(bar,traffic,108,4);
        item(bar,button("画面を広げる",false,()->{
            if (!ready) return;
            desktop.toggleTools.run();
            Toast.makeText(this,"上端中央をタップで操作バー、長押しで解像度を変更",Toast.LENGTH_SHORT).show();
        }),WRAP,8);
        item(bar,button("切断",false,this::back),WRAP,8);
        add(column,bar,0);
        FrameLayout surface=new FrameLayout(this);
        viewport=surface;
        surface.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if (v==viewport && automatic && (r-l!=or-ol || b-t!=ob-ot)) queueLayout();
        });
        surface.setBackgroundColor(Color.BLACK);
        column.addView(surface,new LinearLayout.LayoutParams(MATCH,0,1));
        desktop=new DesktopView(this,session.options,session,session::display);
        desktop.rightCtrlAsWin=prefs.getBoolean("rightCtrlWin",false);
        surface.addView(desktop,new FrameLayout.LayoutParams(MATCH,MATCH,Gravity.CENTER));
        FrameLayout handle=new FrameLayout(this);
        handle.setBackground(new RippleDrawable(ColorStateList.valueOf(0x5572e3cb),
                box(0xcc101c2a,12,LINE),null));
        View grip=new View(this);
        grip.setBackground(box(MINT,2,Color.TRANSPARENT));
        handle.addView(grip,new FrameLayout.LayoutParams(dp(44),dp(4),Gravity.CENTER));
        handle.setContentDescription("操作バーを表示");
        handle.setTooltipText("操作バーを表示");
        handle.setVisibility(View.GONE);
        handle.setOnClickListener(v->{ if (desktop!=null && sessionBar.getVisibility()==View.GONE)
            desktop.toggleTools.run(); });
        handle.setOnLongClickListener(v->{ if (ready) chooseSize(); return true; });
        surface.addView(handle,new FrameLayout.LayoutParams(dp(96),dp(24),Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        desktop.menuHandle=handle;
        desktop.toggleTools=()->{
            boolean hide=sessionBar.getVisibility()==View.VISIBLE;
            int visibility=hide ? View.GONE : View.VISIBLE;
            if (!hide) desktop.releaseAll();
            sessionBar.setVisibility(visibility);
            sessionTools.setVisibility(visibility);
            handle.setVisibility(hide ? View.VISIBLE : View.GONE);
            desktop.requestFocus();
        };
        HorizontalScrollView scroll=new HorizontalScrollView(this);
        sessionTools=scroll;
        LinearLayout tools=stack(true);
        tools.setPadding(dp(8),dp(6),dp(8),dp(6));
        scroll.addView(tools);
        add(column,scroll,0);
        if (session.gpuStream) attachStream(surface,tools);
        capture=button("マウス固定",false,()->{
            if (!ready) return;
            desktop.requestFocus();
            if (desktop.hasPointerCapture()) desktop.releaseAll();
            else desktop.requestPointerCapture();
        });
        desktop.captureChanged=()->{
            if (capture!=null && desktop!=null)
                capture.setText(desktop.hasPointerCapture() ? "Esc で解除" : "マウス固定");
        };
        item(tools,capture,WRAP,0);
        item(tools,button("文字入力",false,this::sendText),WRAP,8);
        sessionSize=button(automatic ? "自動解像度" : dimensions(),false,this::chooseSize);
        item(tools,sessionSize,WRAP,8);
        sessionDpi=button(scaleLabel(),false,this::chooseScale);
        item(tools,sessionDpi,WRAP,8);
        shortcut(tools,"Win",0x15b);
        shortcut(tools,"Win + ←",0x15b,0x14b);
        shortcut(tools,"Win + →",0x15b,0x14d);
        shortcut(tools,"Alt + Tab",0x38,0x0f);
        shortcut(tools,"Ctrl + Alt + Del",0x1d,0x38,0x153);
        shortcut(tools,"Esc",1);
        shortcut(tools,"半角 / 全角",0x29);
        CheckBox win=toggle("右 Ctrl を Win として使う",desktop.rightCtrlAsWin);
        win.setOnCheckedChangeListener((b,checked)->{
            if (desktop==null) return;
            desktop.releaseAll();
            desktop.rightCtrlAsWin=checked;
            prefs.edit().putBoolean("rightCtrlWin",checked).apply();
            desktop.requestFocus();
        });
        item(tools,win,WRAP,8);
        desktop.requestFocus();
        ready=false;
        lastFrames=0;
        java.util.Arrays.fill(stats,0);
        sampleTime=SystemClock.elapsedRealtime();
        root.postDelayed(poll,150);
    }
    private void attachStream(FrameLayout parent,LinearLayout tools) {
        streamActive=false;
        Button stopStream=button("GPU 転送を停止",false,()->{
            if(session!=null) session.probeFrame(null,true);
            desktop.requestFocus();
        });
        stopStream.setVisibility(View.GONE);
        StreamView stream=new StreamView(this,session);
        session.video=stream;
        FrameLayout overlay=stream.overlay();
        parent.addView(overlay,new FrameLayout.LayoutParams(MATCH,MATCH,Gravity.CENTER));
        desktop.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            var params=overlay.getLayoutParams();
            if(params.width!=r-l || params.height!=b-t) {
                params.width=r-l; params.height=b-t; overlay.setLayoutParams(params);
            }
        });
        item(tools,stopStream,WRAP,8);
        LinearLayout panel=stack(false);
        probePanel=panel;
        lastProbe=0;
        panel.setVisibility(View.GONE);
        panel.setBackground(box(BG,14,LINE));
        panel.setPadding(dp(12),dp(12),dp(12),dp(12));
        TextView summary=label("DVC",16,MINT);
        add(panel,summary,0);
        ImageView image=new ImageView(this);
        android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(48,30,android.graphics.Bitmap.Config.ARGB_8888);
        image.setImageBitmap(bitmap);
        panel.addView(image,new LinearLayout.LayoutParams(MATCH,dp(180)));
        add(panel,button("中止して標準映像に戻す",false,()->{
            if (session!=null) session.probeFrame(null,true);
        }),4);
        parent.addView(panel,new FrameLayout.LayoutParams(dp(340),WRAP,Gravity.CENTER));
        root.post(new Runnable(){
            @Override public void run() {
                if (session==null || probePanel!=panel) return;
                int frame=session.probeFrame(probeBytes,false);
                streamActive=frame<0;
                stopStream.setVisibility(streamActive ? View.VISIBLE : View.GONE);
                if (frame>0 && frame!=lastProbe) {
                    for(int i=0;i<probeBytes.length;i++)
                        probeColors[i]=0xff000000 | ((probeBytes[i]&255)*0x010101);
                    bitmap.setPixels(probeColors,0,48,0,0,48,30);
                    image.invalidate();
                    summary.setText(getString(R.string.probe_frame,frame));
                    lastProbe=frame;
                }
                panel.setVisibility(frame>0 ? View.VISIBLE : View.GONE);
                root.postDelayed(this,frame>0 ? 32 : 200);
            }
        });
    }
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        // If a toolbar control has focus, keep physical Windows keys routed to this desktop.
        if (ready && desktop!=null && DesktopView.windowsKey(event.getKeyCode()))
            return desktop.dispatchKeyEvent(event);
        return super.dispatchKeyEvent(event);
    }
    private void showTraffic() {
        if (session==null) return;
        trafficDialog=new AlertDialog.Builder(this).setTitle("通信量と映像の詳細")
                .setMessage("").setPositiveButton("閉じる",null).create();
        trafficDialog.setOnDismissListener(d->{
            trafficDialog=null;
            if (desktop!=null) desktop.requestFocus();
        });
        trafficDialog.show();
        updateTraffic();
    }
    private void updateTraffic() {
        SessionTraffic used=SessionTraffic.now().since(baseline);
        String total=used==null ? "計測不可" : used.total();
        traffic.setText(total);
        traffic.setContentDescription(getString(R.string.traffic_label,total));
        if (trafficDialog!=null) trafficDialog.setMessage(
            (used==null ? "通信量を取得できません。" : used.details())+
            "\n\n"+NETWORK[session.options.profile()]+"　希望 "+session.options.depth()+" bit"+
            "\n接続時の色深度　"+(stats[10]>0 ? stats[10]+" bit" : "確認中")+
            "\nWindows　"+stats[0]+" × "+stats[1]+"　倍率指定 "+scale+"%"+
            "\n表示領域　"+viewport.getWidth()+" × "+viewport.getHeight()+
            "\n映像形式　"+codecLabel()+
            "\n画像の再利用　"+(stats[11]!=0 ? "次回も利用" : session.options.cache()==null ? "接続中のみ" : "永続キャッシュを利用できません")+
            (session.video==null ? "" : "\nGPU 映像転送　"+(!streamActive ? "開始待ち" :
                session.video.showingVideo() ? "動画を表示中" : "標準 RDP で表示中")+
                "\nCompanion の H.264 ハードウェア復号　"+session.video.decodedFrames()+" 枚")+
            "\n標準 RDP の H.264 復号成功数\nハードウェア　"+stats[7]+" 枚\nソフトウェア　"+stats[8]+
            " 枚\n種別不明　"+stats[9]+" 枚"+
            (stats[7]+stats[8]+stats[9]==0 ? "\n標準 RDP での H.264 復号実績はまだありません。" :
                "\n直近の復号器　"+session.decoders.label(stats[5]))+
            "\n\n物理 Win キー受信　押下 "+desktop.winDown+" 回 / 解放 "+desktop.winUp+" 回"+
            "\n接続開始からの累計です。1 MB は 100 万バイトです。");
    }
    private void queueLayout() {
        root.removeCallbacks(resizeDesktop);
        if (ready && stats[6]!=0) root.postDelayed(resizeDesktop,400);
    }
    private final Runnable resizeDesktop=()->{
        if (session==null || viewport==null || !ready || stats[6]==0) return;
        WindowInsets insets=viewport.getRootWindowInsets();
        if (automatic && insets!=null && insets.isVisible(WindowInsets.Type.ime())) return;
        WindowSize wanted=automatic ? WindowSize.fit(viewport.getWidth(),viewport.getHeight()) :
                new WindowSize(SIZES[resolution][0],SIZES[resolution][1]);
        if (wanted==null || (wanted.equals(lastLayout) && lastScale==scale)) return;
        lastLayout=wanted;
        if (lastScale==scale && layoutSent==0 && wanted.width()==stats[0] && wanted.height()==stats[1]) return;
        lastScale=scale;
        session.send(5,wanted.width(),wanted.height(),scale);
        layoutSent=SystemClock.elapsedRealtime();
    };
    private void shortcut(LinearLayout tools,String name,int... keys) {
        item(tools,button(name,false,()->{
            if (ready) { desktop.requestFocus(); desktop.input.chord(keys); }
        }),WRAP,8);
    }
    private void sendText() {
        if (!ready) return;
        desktop.releaseAll();
        EditText e = new EditText(this);
        e.setHint("日本語などをここで変換・確定");
        e.setMinLines(2); e.setMaxLines(6);
        e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(1024)});
        e.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        popup = new AlertDialog.Builder(this).setTitle("Windows に文字を送る").setView(e)
            .setPositiveButton("送信",(d,i)->{ if (desktop!=null) desktop.input.text(e.getText()); })
            .setNegativeButton("キャンセル",null).create();
        popup.setOnDismissListener(d->{ if(desktop!=null) desktop.requestFocus(); });
        popup.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        popup.show();
        e.requestFocus();
    }

    private final Runnable poll=new Runnable() {
        @Override public void run() {
            if(session==null) return;
            int previous=stats[6];
            session.poll(stats);
            updateTraffic();
            if (stats[0]>0 && stats[1]>0) {
                desktop.size(stats[0],stats[1]);
                if (!ready) {
                    ready=true;
                    book.connected(new ConnectionBook.Pc(session.pcName(),session.options.host(),session.options.port()));
                    refreshBook();
                    if (session.saveAfterConnect(passwords))
                        Toast.makeText(MainActivity.this,"パスワードを保存しました",Toast.LENGTH_SHORT).show();
                    desktop.requestFocus();
                }
                long now=SystemClock.elapsedRealtime();
                int pictures=stats[7]+stats[8]+stats[9];
                if (pictures!=previousPictures) {
                    android.util.Log.i("AuraRdpStats","codec="+stats[3]+" hw="+stats[7]+
                            " sw="+stats[8]+" unclassified="+stats[9]);
                    previousPictures=pictures;
                }
                if (stats[6]==0) { lastLayout=null; layoutSent=0; }
                else if (previous==0) queueLayout();
                if (layoutSent!=0 && lastLayout!=null) {
                    if (stats[0]==lastLayout.width() && stats[1]==lastLayout.height()) layoutSent=0;
                    else if (stats[6]<0 || now-layoutSent>6000) {
                        layoutSent=0;
                        Toast.makeText(MainActivity.this,"解像度を変更できないため、画面を拡縮します。",Toast.LENGTH_SHORT).show();
                    }
                }
                int fps=Math.round((stats[2]-lastFrames)*1000f/Math.max(1,now-sampleTime));
                sampleTime=now; lastFrames=stats[2];
                String codec=codecLabel();
                if (stats[3]>1) codec+=" · "+session.decoders.label(stats[5]);
                else if (stats[5]==-1) codec+=" · AVC 初期化不可（互換動作）";
                if (stats[4]>=0) codec+=getString(R.string.decode_ms,stats[4]/1000.0);
                status.setText(getString(R.string.status, session.options.host(),stats[0],stats[1],codec,fps));
            }
            root.postDelayed(this,ready && layoutSent==0 ? 1000 : 150);
        }
    };

    @Override public void cursor(Session s,int[] pixels,int width,int x,int y) {
        if(session==s) desktop.cursor(pixels,width,x,y);
    }
    @Override public void cursorPosition(Session s,int x,int y) {
        if(session==s) desktop.cursorPosition(x,y);
    }
    @Override public void prompt(Session s,String fp,String old) {
        if (s!=session || isFinishing()) { s.decide(0); return; }
        String message=s.options.host()+":"+s.options.port()+"\n\n接続先の管理者に SHA-256 指紋を確認してください。一致しない場合は中止してください。\n\n"+fp+
                (old==null ? "" : "\n\n以前の指紋\n"+old);
        popup=new AlertDialog.Builder(this)
            .setTitle(old==null ? "証明書の確認が必要です" : "接続先の証明書が変わりました")
            .setMessage(message).setNegativeButton("中止",(d,i)->s.decide(0))
            .setNeutralButton("今回のみ",(d,i)->s.decide(2))
            .setPositiveButton("確認して保存",(d,i)->s.decide(1))
            .setOnCancelListener(d->s.decide(0)).show();
    }
    private void back() {
        if (session==null) { finish(); return; }
        if (desktop.hasPointerCapture()) { desktop.releaseAll(); return; }
        if (sessionBar.getVisibility()==View.GONE) { desktop.toggleTools.run(); return; }
        if (!ready) { session.disconnect(); return; }
        popup=new AlertDialog.Builder(this).setTitle("Windows から切断しますか？")
            .setNegativeButton("戻る",null).setPositiveButton("切断",(d,i)->{
                if (session!=null) session.disconnect();
            }).show();
    }
    // Only API 31–32 need this callback. API 33+ uses OnBackInvokedDispatcher in onCreate.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { back(); }
    @Override public void ended(Session s,String error) {
        if (session!=s) return;
        root.removeCallbacks(poll);
        root.removeCallbacks(resizeDesktop);
        SessionTraffic used=SessionTraffic.now().since(baseline);
        if (trafficDialog!=null) trafficDialog.dismiss();
        if (session.video!=null) { session.video.finish(); session.video=null; }
        viewport=null; sessionSize=null; sessionDpi=null; traffic=null; probePanel=null;
        if (popup!=null) popup.dismiss();
        session=null; ready=false;
        root.removeAllViews(); desktop=null;
        sessionBar=null; sessionTools=null; capture=null; status=null; popup=null;
        root.addView(login);
        refreshSaved();
        boolean failed=error!=null && !error.isEmpty();
        hint.setTextColor(failed ? WARN : MUTED);
        boolean denied=failed && (error.contains("LOGON_FAILURE") || error.contains("AUTHENTICATION_FAILED"));
        String summary=used==null ? "切断しました。" :
                getString(R.string.traffic_final,used.total(),SessionTraffic.bytes(used.rx()),SessionTraffic.bytes(used.tx()));
        hint.setText(!failed ? summary : "接続を終了しました  ·  "+error+
            (denied ? "\nWindows のサインインに失敗しました。" :
             "\n接続先とネットワークを確認してください。描画に問題があれば互換モードをお試しください。"));
        if ("VAULT_READ".equals(error) || "VAULT_WRITE".equals(error)) {
            remember.setChecked(false);
            String reason="VAULT_READ".equals(error) ? "保存したパスワードを読み出せません。" : "パスワードを暗号化できません。";
            hint.setText(getString(R.string.vault_failure,reason));
            password.setError(reason);
        } else if (denied) {
            if (passwords.has(activeId)) remember.setChecked(false);
            String advice=microsoft.isChecked() ?
                "Microsoft アカウントのメールアドレスとパスワードを確認してください。PIN は使えません。" :
                "ユーザー名とパスワードを確認してください。Microsoft アカウントの場合はチェックを入れ、メールアドレスを入力します。";
            new AlertDialog.Builder(this).setTitle("Windows にサインインできません")
                    .setMessage(advice+"\n\n"+error).setPositiveButton("入力に戻る",null).show();
        }
        password.requestFocus();
    }
    @Override protected void onStart() {
        super.onStart();
        if (session!=null) session.hide(false);
    }
    @Override protected void onStop() {
        if (session!=null) session.hide(true);
        if (pcDialog!=null) pcDialog.dismiss();
        if (discovery!=null) { discovery.stop(); discovery=null; }
        super.onStop();
    }
    @Override protected void onDestroy() {
        root.removeCallbacks(poll);
        root.removeCallbacks(resizeDesktop);
        if (trafficDialog!=null) trafficDialog.dismiss();
        if (popup!=null) popup.dismiss();
        if (session!=null) {
            if (session.video!=null) session.video.finish();
            session.disconnect(); session=null;
        }
        super.onDestroy();
    }
}
