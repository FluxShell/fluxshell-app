using System.Globalization;
using System.IO;
using System.Windows;
using System.Windows.Input;
using System.Windows.Media;

namespace FluxShell.Desktop;
internal sealed class TerminalView : FrameworkElement,IDisposable {
    readonly VtScreen screen=new(80,24);
    readonly ConPty pty;
    readonly Typeface font=new("Consolas");
    readonly double cw,ch;
    readonly int fontSize;
    readonly string? cleanupConfigPath;
    int start=-1,end=-1;
    bool closed;
    internal event Action? Ended;
    public TerminalView(string exe,string args,int fontSize,IReadOnlyDictionary<string,string>? environment=null,string? cleanupConfigPath=null){
        this.fontSize=fontSize;this.cleanupConfigPath=cleanupConfigPath;Focusable=true;ClipToBounds=true;
        var sample=Format("M",Brushes.White,false);cw=sample.WidthIncludingTrailingWhitespace;ch=Math.Ceiling(sample.Height);
        pty=new ConPty(exe,args,80,24,environment);screen.Reply=Send;
        pty.Run(s=>Dispatcher.BeginInvoke(()=>{if(!closed){screen.Feed(s);InvalidateVisual();}}),
            ()=>{SshCommandCleanup();Dispatcher.BeginInvoke(()=>Ended?.Invoke());});
        SizeChanged+=(_,_)=>{if(ActualWidth<cw||ActualHeight<ch)return;int w=(int)(ActualWidth/cw),h=(int)(ActualHeight/ch);
            if(w==screen.Cells.GetLength(1)&&h==screen.Cells.GetLength(0))return;screen.Resize(w,h);pty.Resize(w,h);start=end=-1;InvalidateVisual();};
    }
    void SshCommandCleanup(){try{if(!string.IsNullOrEmpty(cleanupConfigPath)&&System.IO.File.Exists(cleanupConfigPath)&&cleanupConfigPath.EndsWith(".conf",StringComparison.OrdinalIgnoreCase))System.IO.File.Delete(cleanupConfigPath);}catch{}}
    FormattedText Format(string s,Brush color,bool bold)=>new(s,CultureInfo.InvariantCulture,FlowDirection.LeftToRight,
        bold?new Typeface(font.FontFamily,FontStyles.Normal,FontWeights.Bold,FontStretches.Normal):font,fontSize,color,VisualTreeHelper.GetDpi(this).PixelsPerDip);
    static SolidColorBrush Brush(int rgb)=>new(Color.FromRgb((byte)(rgb>>16),(byte)(rgb>>8),(byte)rgb));
    protected override void OnRender(DrawingContext dc){
        dc.DrawRectangle(Brush(VtScreen.Background),null,new Rect(RenderSize));
        var cells=screen.Cells;int w=cells.GetLength(1);
        for(int y=0;y<cells.GetLength(0);y++)for(int x=0;x<w;x++){
            var c=cells[y,x];int pos=y*w+x;bool selected=start>=0&&pos>=Math.Min(start,end)&&pos<=Math.Max(start,end);
            if(selected||c.Glyph!=0&&c.Back!=VtScreen.Background)dc.DrawRectangle(Brush(selected?0x365679:c.Back),null,new Rect(x*cw,y*ch,cw,ch));
            if(c.Glyph>' ')dc.DrawText(Format(c.Glyph.ToString(),Brush(c.Fore),c.Bold),new Point(x*cw,y*ch));
        }
        if(IsKeyboardFocused&&screen.Visible)dc.DrawRectangle(Brush(0x4ade80),null,new Rect(screen.X*cw,(screen.Y+1)*ch-2,cw,2));
    }
    int Position(Point p)=>Math.Clamp((int)(p.Y/ch),0,screen.Cells.GetLength(0)-1)*screen.Cells.GetLength(1)+Math.Clamp((int)(p.X/cw),0,screen.Cells.GetLength(1)-1);
    protected override void OnMouseLeftButtonDown(MouseButtonEventArgs e){Focus();CaptureMouse();start=end=Position(e.GetPosition(this));InvalidateVisual();}
    protected override void OnMouseMove(MouseEventArgs e){if(IsMouseCaptured){end=Position(e.GetPosition(this));InvalidateVisual();}}
    protected override void OnMouseLeftButtonUp(MouseButtonEventArgs e){ReleaseMouseCapture();}
    internal void Copy(){if(start<0)return;var s=new System.Text.StringBuilder();int w=screen.Cells.GetLength(1);
        for(int i=Math.Min(start,end);i<=Math.Max(start,end);i++){if(i>Math.Min(start,end)&&i%w==0)s.AppendLine();char c=screen.Cells[i/w,i%w].Glyph;s.Append(c==0?' ':c);}Clipboard.SetText(s.ToString());}
    internal void Paste(){if(Clipboard.ContainsText()){string s=Clipboard.GetText().Replace("\r\n","\r").Replace('\n','\r');Send(screen.BracketedPaste?"\x1b[200~"+s+"\x1b[201~":s);}}
    void Send(string s){try{pty.Send(s);}catch(IOException){}}
    protected override void OnTextInput(TextCompositionEventArgs e){Send(e.Text);e.Handled=true;}
    protected override void OnPreviewKeyDown(KeyEventArgs e){
        var mods=Keyboard.Modifiers;if(mods==(ModifierKeys.Control|ModifierKeys.Shift)){
            if(e.Key==Key.C){Copy();e.Handled=true;return;}if(e.Key==Key.V){Paste();e.Handled=true;return;}}
        string prefix=screen.ApplicationCursor?"\x1bO":"\x1b[";
        string? seq=mods==ModifierKeys.Control&&e.Key>=Key.A&&e.Key<=Key.Z?((char)(1+(int)e.Key-(int)Key.A)).ToString():e.Key switch {
            Key.Up=>prefix+"A",Key.Down=>prefix+"B",Key.Right=>prefix+"C",Key.Left=>prefix+"D",Key.Home=>prefix+"H",Key.End=>prefix+"F",
            Key.Delete=>"\x1b[3~",Key.Insert=>"\x1b[2~",Key.PageUp=>"\x1b[5~",Key.PageDown=>"\x1b[6~",Key.Enter=>"\r",Key.Tab=>"\t",Key.Back=>"\x7f",Key.Escape=>"\x1b",_=>null};
        if(seq!=null){Send(seq);e.Handled=true;}
    }
    public void Dispose(){closed=true;pty.Dispose();SshCommandCleanup();}
}
