using System;
using System.Drawing;
using System.Windows.Forms;
using System.Runtime.InteropServices;
public sealed partial class AuraDvcProbe {
    static ComboBox Choice(Form form,int x,int width,string title,string[] values,int index) {
        var name=new Label { Text=title,Left=x,Top=100,Width=width,Height=24 };
        var choice=new ComboBox { Left=x,Top=126,Width=width,DropDownStyle=ComboBoxStyle.DropDownList };
        choice.Items.AddRange(values);
        choice.SelectedIndex=index;
        form.Controls.Add(name);
        form.Controls.Add(choice);
        return choice;
    }
    public static void Panel() {
        Application.EnableVisualStyles();
        using(var panel=new Form())
        using(var font=new Font("Yu Gothic UI",10))
        using(var heading=new Font("Yu Gothic UI",15,FontStyle.Bold)) {
            panel.Text="Aura RDP   /   GPU 映像転送";
            panel.Font=font;
            panel.AutoScaleMode=AutoScaleMode.Dpi;
            panel.AutoScaleDimensions=new SizeF(96,96);
            panel.ClientSize=new Size(504,390);
            panel.StartPosition=FormStartPosition.CenterScreen;
            panel.FormBorderStyle=FormBorderStyle.FixedDialog;
            panel.MaximizeBox=false;
            panel.BackColor=Color.FromArgb(16,28,44);
            panel.ForeColor=Color.White;
            panel.Controls.Add(new Label { Text="デスクトップ転送を試す",Left=22,Top=16,AutoSize=true,Font=heading });
            panel.Controls.Add(new Label { Text="この画面全体を接続中の Aura に送ります。録画はしません。\nWindows の解像度と表示倍率はそのままです。",Left=24,Top=53,Width=462,Height=45 });
            var scale=Choice(panel,24,132,"動く部分の解像度",new[]{"50%","75%","100%"},1);
            var rate=Choice(panel,176,155,"H.264 目標帯域",new[]{"1.2 Mbps","2.5 Mbps","5 Mbps","10 Mbps"},1);
            var duration=Choice(panel,350,128,"試す時間",new[]{"30 秒","1 分","2 分","5 分"},2);
            var nativeText=new CheckBox { Text="小さな領域は等倍で転送（Aura 0.1.10 以降）",Checked=true,
                Left=24,Top=162,Width=454,Height=32 };
            panel.Controls.Add(nativeText);
            var detail=new Label {Left=24,Top=211,Width=460,Height=93,ForeColor=Color.FromArgb(191,210,225),
                Text="静止部分は標準 RDP、動く範囲は H.264 で約 30 fps。\n左下の AUTO が試験中の目印です。STOP で終了します。転送中はウィンドウのサイズを変えないでください。"};
            panel.Controls.Add(detail);
            var start=new Button { Text="転送を開始",Left=24,Top=316,Width=454,Height=44,FlatStyle=FlatStyle.Flat,
                BackColor=Color.Aquamarine,ForeColor=panel.BackColor };
            panel.Controls.Add(start);
            start.Click+=(o,e)=>{
                start.Enabled=false;
                panel.Hide();
                try {
                    int bitrate=new[]{1200,2500,5000,10000}[rate.SelectedIndex];
                    int seconds=new[]{30,60,120,300}[duration.SelectedIndex];
                    RunDesktop(false,50+25*scale.SelectedIndex,30,bitrate,seconds,false,5000,true,false,true,false,!nativeText.Checked);
                    detail.Text="試験が終了しました。通常表示に戻りました。\n"+lastResult;
                } catch(OperationCanceledException) {
                    detail.Text="転送を中止しました。もう一度試す場合は転送を開始してください。";
                } catch(InvalidOperationException err) {
                    detail.Text=err.Message;
                } catch(Exception err) {
                    detail.Text="試験を終了しました。接続時の DVC 許可と 32 bit 設定を確認してください。Aura 側で中止した場合は再接続が必要です。\n"+err.Message;
                } finally {
                    panel.Show();
                    start.Enabled=true;
                }
            };
            var refresh=new System.Windows.Forms.Timer { Interval=2000 };
            refresh.Tick+=(o,e)=>{ if(panel.Visible && !Remote()) panel.Close(); };
            using(refresh) { refresh.Start(); Application.Run(panel); }
        }
    }
    static string lastResult;
}
