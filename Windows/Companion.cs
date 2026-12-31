using System;
using System.Drawing;
using System.IO;
using System.Reflection;
using System.Security.Cryptography;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;
[assembly: AssemblyTitle("Aura RDP Companion")]
[assembly: AssemblyProduct("Aura RDP Companion")]
[assembly: AssemblyDescription("Windows GPU video sender for Aura RDP")]
[assembly: AssemblyVersion("0.1.12.0")]
[assembly: AssemblyCopyright("Copyright 2026 Aura RDP contributors")]

public sealed partial class AuraDvcProbe {
    [DllImport("kernel32.dll",SetLastError=true)]
    static extern bool SetDefaultDllDirectories(uint flags);
    [DllImport("kernel32.dll",CharSet=CharSet.Unicode,SetLastError=true)]
    static extern IntPtr LoadLibraryEx(string file,IntPtr reserved,uint flags);
    static readonly string Folder=Path.Combine(Environment.GetFolderPath(
        Environment.SpecialFolder.LocalApplicationData),"AuraRDP","Companion");
    static byte[] Resource(string name) {
        using(var input=Assembly.GetExecutingAssembly().GetManifestResourceStream(name))
        using(var stream=new MemoryStream()) { input.CopyTo(stream); return stream.ToArray(); }
    }
    // Extract the exact library from this EXE, never resolve it from the working directory.
    static void InstallLibrary(string folder) {
        if(!SetDefaultDllDirectories(0x800)) throw new System.ComponentModel.Win32Exception();
        byte[] bytes=Resource("AuraScale.dll");
        using(var sha=SHA256.Create()) {
            string digest=BitConverter.ToString(sha.ComputeHash(bytes));
            string path=Path.Combine(folder,"native",digest.Replace("-",""));
            Directory.CreateDirectory(path);
            string dll=Path.Combine(path,"AuraScale.dll");
            if(!File.Exists(dll)) {
                string temp=dll+"."+Guid.NewGuid().ToString("N");
                File.WriteAllBytes(temp,bytes);
                try { File.Move(temp,dll); }
                catch(IOException) { if(!File.Exists(dll)) throw; }
                finally { File.Delete(temp); }
            }
            using(var input=File.Open(dll,FileMode.Open,FileAccess.Read,FileShare.Read)) {
                if(BitConverter.ToString(sha.ComputeHash(input))!=digest)
                    throw new InvalidDataException("GPU ライブラリを検証できません。"+dll);
                if(LoadLibraryEx(dll,IntPtr.Zero,0x800)==IntPtr.Zero)
                    throw new System.ComponentModel.Win32Exception();
            }
        }
    }

    [STAThread] static int Main(string[] args) {
        bool test=args.Length==1 && args[0]=="--self-test";
        try {
            bool first;
            using(var instance=new Mutex(true,test ? null : @"Local\AuraRDP.Companion",out first)) {
                if(!first) { MessageBox.Show("このセッションでは既に起動しています。","Aura RDP"); return 0; }
                SetThreadDpiAwarenessContext(new IntPtr(-4));
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);
                string folder=test ? Path.Combine(AppDomain.CurrentDomain.BaseDirectory,"self-test") : Folder;
                InstallLibrary(folder);
                using(var window=new CompanionWindow(test,folder)) {
                    if(test) {
                        Check();
                        NvSmoke.Run();
                        window.Test();
                    } else Application.Run(window);
                }
            }
            return 0;
        } catch(Exception err) {
            if(test) Console.Error.WriteLine(err.ToString());
            else MessageBox.Show(err.Message,"Aura RDP Companion",MessageBoxButtons.OK,MessageBoxIcon.Error);
            return 1;
        }
    }

    sealed class CompanionWindow : Form {
        static readonly Color Night=Color.FromArgb(11,20,32), PanelColor=Color.FromArgb(22,38,56),
            Mint=Color.FromArgb(114,227,203), Ink=Color.FromArgb(235,245,255),
            Muted=Color.FromArgb(166,190,211), Amber=Color.FromArgb(255,207,131);
        static readonly int[] Rates={1200,2500,5000,10000};
        static readonly int[] Times={30,60,120,300,0};
        readonly string settings;
        readonly float factor;
        readonly Label state,guide,result,amount,frames,screen;
        readonly Button start,check;
        readonly CheckBox native;
        readonly RadioButton[][] choices=new RadioButton[3][];
        readonly System.Windows.Forms.Timer timer=new System.Windows.Forms.Timer();
        readonly NotifyIcon tray;
        readonly ContextMenuStrip menu=new ContextMenuStrip();
        bool busy,canStart;
        string previous;
        int Px(int px) {return (int)Math.Round(px*factor);}
        T Add<T>(T control,int x,int y,int w,int h) where T:Control {
            control.SetBounds(Px(x),Px(y),Px(w),Px(h));
            Controls.Add(control);
            return control;
        }
        Font Face(int px,bool bold) {
            return new Font("Yu Gothic UI",Px(px),bold ? FontStyle.Bold : FontStyle.Regular,GraphicsUnit.Pixel);
        }
        Label Caption(string text,int x,int y,int w,int h,int size,Color color,bool bold=false) {
            return Add(new Label {Text=text,ForeColor=color,Font=Face(size,bold),
                TextAlign=ContentAlignment.MiddleLeft,UseMnemonic=false},x,y,w,h);
        }
        Button Command(string text,int x,int y,int w,bool primary) {
            var b=Add(new Button {Text=text,FlatStyle=FlatStyle.Flat,Font=Face(15,true),
                ForeColor=primary ? Night : Mint,BackColor=primary ? Mint : PanelColor,Cursor=Cursors.Hand},x,y,w,44);
            b.FlatAppearance.BorderSize=0;
            return b;
        }
        void Row(int row,int y,string title,string[] labels,int selected) {
            Caption(title,26,y,150,36,14,Ink,true);
            var group=Add(new Panel(),178,y,354,36);
            group.AccessibleName=title;
            var buttons=choices[row]=new RadioButton[labels.Length];
            for(int i=0;i<labels.Length;i++) {
                int left=i*Px(358)/labels.Length;
                var b=buttons[i]=new RadioButton {Text=labels[i],TextAlign=ContentAlignment.MiddleCenter,
                    Appearance=Appearance.Button,FlatStyle=FlatStyle.Flat,Cursor=Cursors.Hand,
                    ForeColor=Muted,BackColor=PanelColor,UseVisualStyleBackColor=false,AccessibleName=title+" "+labels[i]};
                b.SetBounds(left,0,(i+1)*Px(358)/labels.Length-Px(4)-left,Px(36));
                b.FlatAppearance.BorderSize=0;
                b.FlatAppearance.CheckedBackColor=Color.FromArgb(25,76,77);
                b.FlatAppearance.MouseOverBackColor=Color.FromArgb(39,66,84);
                b.CheckedChanged+=(o,e)=>{b.ForeColor=b.Checked ? Mint : Muted;};
                group.Controls.Add(b);
            }
            buttons[selected].Checked=true;
        }
        int Pick(int index) { return Array.FindIndex(choices[index],b=>b.Checked); }
        static int[] Parse(string data) {
            string[] items=data.Split(',');
            int[] values={1,1,4,1};
            int[] limits={3,4,Times.Length,2};
            if(items.Length==4) for(int i=0;i<4;i++) {
                int value;
                if(Int32.TryParse(items[i],out value) && value>=0 && value<limits[i]) values[i]=value;
            }
            return values;
        }
        void Save() {
            try { File.WriteAllText(settings,String.Join(",",Pick(0),Pick(1),Pick(2),native.Checked ? 1 : 0)); }
            catch(IOException) { result.Text="設定を保存できませんでした。"; }
            catch(UnauthorizedAccessException) { result.Text="設定フォルダーへの書き込みを許可してください。"; }
        }
        public CompanionWindow(bool test,string folder) {
            settings=Path.Combine(folder,test ? "AuraRDP-"+Guid.NewGuid().ToString("N")+".txt" : "settings-v1.txt");
            string data="";
            if(!test && File.Exists(settings)) {
                try {data=File.ReadAllText(settings);}
                catch(IOException) {} catch(UnauthorizedAccessException) {}
            }
            var prefs=Parse(data);
            AutoScaleMode=AutoScaleMode.None;
            using(var g=Graphics.FromHwnd(IntPtr.Zero))
                factor=Math.Min(g.DpiX/96f,Math.Max(1f,(Screen.PrimaryScreen.WorkingArea.Height-60)/566f));
            Text="Aura RDP Companion";
            Icon=Icon.ExtractAssociatedIcon(Application.ExecutablePath);
            Font=Face(14,false);
            StartPosition=FormStartPosition.CenterScreen;
            FormBorderStyle=FormBorderStyle.FixedSingle;
            MaximizeBox=false;
            BackColor=Night; ForeColor=Ink;
            ClientSize=new Size(Px(558),Px(566));
            Add(new PictureBox {Image=Icon.ToBitmap(),SizeMode=PictureBoxSizeMode.Zoom},24,22,46,46);
            Caption("Aura RDP",82,14,245,34,23,Ink,true);
            Caption("Windows Companion   /   0.1.12",83,45,208,23,13,Muted);
            var license=Add(new LinkLabel {Text="ライセンス",LinkColor=Muted,ActiveLinkColor=Mint,VisitedLinkColor=Muted,
                LinkBehavior=LinkBehavior.HoverUnderline,TextAlign=ContentAlignment.MiddleLeft,Font=Face(12,false)},294,45,82,23);
            license.LinkClicked+=(o,e)=>ShowLicense();
            state=Caption("",380,23,152,36,14,Mint,true);
            state.TextAlign=ContentAlignment.MiddleRight;
            guide=Caption("",26,81,506,48,14,Ink);
            Add(new Panel {BackColor=PanelColor},26,139,506,1);
            Caption("GPU 映像転送（実験機能）",26,151,226,32,17,Ink,true);
            screen=Caption("",252,151,280,32,13,Muted);
            screen.TextAlign=ContentAlignment.MiddleRight;
            Row(0,195,"動く部分の解像度",new[]{"50%","75%","100%"},prefs[0]);
            Row(1,241,"目標帯域  (Mbps)",new[]{"1.2","2.5","5","10"},prefs[1]);
            Row(2,287,"自動停止",new[]{"30 秒","1 分","2 分","5 分","なし"},prefs[2]);
            native=Add(new CheckBox {Text="小さな領域は等倍で転送する",Checked=prefs[3]==1,Cursor=Cursors.Hand},27,335,300,30);
            var reset=Add(new Button {Text="初期値に戻す",FlatStyle=FlatStyle.Flat,ForeColor=Muted,Cursor=Cursors.Hand},409,335,123,30);
            reset.FlatAppearance.BorderSize=0;
            reset.Click+=(o,e)=>{choices[0][1].Checked=choices[1][1].Checked=choices[2][4].Checked=true;native.Checked=true;};
            start=Command("転送を開始",26,380,344,true);
            check=Command("GPU を確認",380,380,152,false);
            start.Click+=(o,e)=>Transfer();
            check.Click+=(o,e)=>CheckGpu();
            Caption("接続中の Aura にデスクトップ全体を送ります。録画はしません。",26,431,506,27,13,Muted);
            Add(new Panel {BackColor=PanelColor},26,471,506,1);
            result=Caption("前回の転送",26,483,506,25,14,Muted,true);
            amount=Caption("映像データ   —",26,510,284,33,16,Ink,true);
            frames=Caption("復号   —",320,510,212,33,16,Ink,true);
            frames.TextAlign=ContentAlignment.MiddleRight;
            menu.Items.Add("転送を停止",null,(o,e)=>StopRequested=true);
            tray=new NotifyIcon {Icon=Icon,Text="Aura RDP",ContextMenuStrip=menu};
            timer.Interval=1300;
            timer.Tick+=(o,e)=>RefreshStatus();
            if(!test) {
                RefreshStatus(); timer.Start();
                FormClosing+=(o,e)=>{if(busy){e.Cancel=true;StopRequested=true;}else Save();};
            }
        }
        void ShowLicense() {
            using(var dialog=new Form {Text="Aura RDP Companion  /  ライセンス",Icon=Icon,
                StartPosition=FormStartPosition.CenterParent,ClientSize=new Size(Px(520),Px(410))}) {
                dialog.Controls.Add(new TextBox {Dock=DockStyle.Fill,Multiline=true,ReadOnly=true,ScrollBars=ScrollBars.Vertical,
                    ForeColor=Ink,BackColor=PanelColor,Font=Font,Text=System.Text.Encoding.UTF8.GetString(Resource("LICENSE"))
                        .Replace("\r","").Replace("\n","\r\n")+"\r\n\r\nnvEncodeAPI.h\r\n"+
                        System.Text.Encoding.UTF8.GetString(Resource("NVENC-Header")).Replace("\r","").Replace("\n","\r\n")});
                dialog.ShowDialog(this);
            }
        }
        void RefreshStatus() {
            if(busy) return;
            bool rdp=Remote(),single=Screen.AllScreens.Length==1;
            var size=Screen.PrimaryScreen.Bounds.Size;
            string id=rdp+"/"+single+"/"+size;
            if(id==previous) return;
            previous=id;
            screen.Text=String.Format("{0} × {1}   ·   H.264   ·   30 fps",size.Width,size.Height);
            state.Text=rdp ? "●   RDP 接続中" : "○   RDP 接続待ち";
            state.ForeColor=rdp ? Mint : Amber;
            canStart=rdp && single;
            start.Enabled=canStart;
            start.BackColor=canStart ? Mint : Color.FromArgb(57,74,91);
            guide.Text=!rdp ? "Aura RDP で「GPU 映像転送（実験機能）」をオンにして、\n色数を 32 bit に設定し、この PC に接続してください。"
                : !single ? "転送には Windows のリモート画面を 1 台に設定してください。"
                : "この画面を接続中の Aura に送ります。録画はしません。\n左下の STOP、通知領域、Aura の操作バーから停止できます。";
        }
        void CheckGpu() {
            if(busy) return;
            busy=true; check.Enabled=start.Enabled=false;
            check.Text="確認中…"; check.Refresh();
            try {
                using(var encoder=new NvStream()) {
                    Marshal.Release(encoder.Device());
                    encoder.Adaptive=true;
                    encoder.Start(1920,1080,75,30,2500);
                }
                result.Text="GPU の確認に成功しました。D3D11 と NVENC を利用できます。";
            } catch(Exception e) { ShowError(e,true); }
            finally { busy=false; check.Text="GPU を確認"; check.Enabled=true; start.Enabled=canStart; }
        }
        void ShowError(Exception e,bool gpu) {
            string reason=gpu || e.Message.Contains("NVENC") || e.Message.Contains("D3D11") ?
                "NVIDIA GPU と NVENC 対応ドライバーを確認してください。" :
                e is InvalidOperationException ? "" :
                e.Message.Contains("Display changed") ? "画面サイズが変わりました。再度転送を開始してください。" :
                "Aura RDP の「GPU 映像転送（実験機能）」と 32 bit 設定、接続状態を確認してください。";
            result.Text=gpu ? "GPU を利用できません" : "転送を終了しました";
            MessageBox.Show(reason+(reason.Length==0 ? "" : "\n\n")+e.Message,Text,MessageBoxButtons.OK,MessageBoxIcon.Warning);
        }
        void Transfer() {
            if(busy || !canStart || !Remote()) return;
            busy=true; Save();
            int seconds=Times[Pick(2)];
            Exception failure=null;
            try {
                Hide(); tray.Visible=true;
                tray.Text="Aura RDP   転送を準備中";
                Progress=(bytes,decoded,value)=>{
                    string clock=seconds==0 ? "経過 "+TimeSpan.FromSeconds(value).ToString("c") : "残り "+value+" 秒";
                    string tip=String.Format("Aura RDP  {0}\nH.264 {1:F1} MB  復号 {2} 枚",clock,bytes/1e6,decoded);
                    tray.Text=tip.Length>63 ? tip.Substring(0,63) : tip;
                };
                RunDesktop(false,50+25*Pick(0),30,Rates[Pick(1)],seconds,false,5000,true,false,true,false,!native.Checked);
                result.Text="前回の転送   ·   H.264 と標準映像の合計（通信ヘッダーを除く）";
                amount.Text=String.Format("映像データ   {0:F2} MB",(VideoBytes+GraphicsBytes)/1e6);
                frames.Text=String.Format("復号   {0:N0} 枚",DecodedFrames);
            } catch(OperationCanceledException) {result.Text="転送を中止しました。";}
            catch(Exception e) {failure=e;}
            finally {
                Progress=null; tray.Visible=false; busy=false; previous=null;
                Show(); RefreshStatus(); Activate();
            }
            if(failure!=null) ShowError(failure,false);
        }
        public void Test() {
            if(Pick(0)!=1 || Pick(1)!=1 || Times[Pick(2)]!=0 || !native.Checked ||
                Parse("3,0,9,1")[0]!=1 || Parse("0,2,1,0")[1]!=2 || Times[Parse("1,1,2,1")[2]]!=120)
                throw new InvalidDataException("Settings");
            if(!Running(0,315001) || !Running(0,30L*86400000) || Running(120000,120000) ||
                !Running(120000,119999) || PaceOptions(5000,true,true,0x500)!=0xc0001388u ||
                PaceOptions(5000,true,false,0)!=0x80001388u)
                throw new InvalidDataException("Stream duration");
            try { PaceOptions(5000,true,true,0x100); throw new Exception("Legacy receiver accepted continuous mode"); }
            catch(InvalidOperationException) {}
            var first=new uint[9]; var last=new uint[9];
            first[3]=ContinuousCap; first[4]=0xfffffff0; last[6]=2; last[4]=16;
            if(GraphicsDelta(first,last)!=4294967328L) throw new Exception("Long session counter");
            first[3]=0;
            if(GraphicsDelta(first,last)!=32) throw new Exception("Legacy counter wrap");
            Console.WriteLine("PASS continuous and timed sessions, legacy negotiation, 64-bit video totals");
            RefreshStatus();
            if(start.Enabled!= (Remote() && Screen.AllScreens.Length==1)) throw new Exception("RDP gate");
            ShowInTaskbar=false; Opacity=0; Show(); PerformLayout();
            foreach(Control c in Controls) c.CreateControl();
            using(var image=new Bitmap(Width,Height)) {
                DrawToBitmap(image,new Rectangle(0,0,Width,Height));
                image.Save(Path.Combine(AppDomain.CurrentDomain.BaseDirectory,"companion-preview.png"));
            }
            choices[1][3].PerformClick();
            if(Pick(1)!=3 || Pick(0)!=1 || Pick(2)!=4) throw new Exception("Choice selection");
            try {
                native.Checked=false; Save();
                if(File.ReadAllText(settings)!="1,3,4,0") throw new Exception("Settings persistence");
            } finally { File.Delete(settings); }
            Hide();
        }
        protected override void Dispose(bool disposing) {
            if(disposing) {
                timer.Dispose();
                if(tray!=null) tray.Dispose();
                menu.Dispose();
            }
            base.Dispose(disposing);
        }
    }
}
