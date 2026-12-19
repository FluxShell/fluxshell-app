using System.Text;
namespace FluxShell.Desktop;

internal readonly record struct Cell(char Glyph,int Fore,int Back,bool Bold);
internal sealed class VtScreen {
    internal const int Text=0xe2e8f0, Background=0x090d10;
    static readonly int[] Colors=[0x101418,0xcd3131,0x0dbc79,0xe5e510,0x2472c8,0xbc3fbc,0x11a8cd,0xe5e5e5,0x666666,0xf14c4c,0x23d18b,0xf5f543,0x3b8eea,0xd670d6,0x29b8db,0xffffff];
    internal Cell[,] Cells {get;private set;}
    Cell[,]? primary;
    internal int X,Y;
    internal bool Visible=true,ApplicationCursor,BracketedPaste;
    internal Action<string>? Reply {get;set;}
    int savedX,savedY,mainX,mainY,fore=Text,back=Background,state,top,bottom;
    bool bold,inverse,wrap=true,pending;
    readonly StringBuilder command=new();
    int W=>Cells.GetLength(1);
    int H=>Cells.GetLength(0);
    internal VtScreen(int w,int h){Cells=new Cell[h,w];bottom=h-1;}
    internal void Resize(int w,int h){
        Cell[,] Copy(Cell[,] a){var b=new Cell[h,w];for(int y=0;y<Math.Min(h,a.GetLength(0));y++)for(int x=0;x<Math.Min(w,a.GetLength(1));x++)b[y,x]=a[y,x];return b;}
        Cells=Copy(Cells);if(primary!=null)primary=Copy(primary);top=0;bottom=h-1;Clamp();pending=false;
    }
    void Clamp(){X=Math.Clamp(X,0,W-1);Y=Math.Clamp(Y,0,H-1);}
    Cell Paint(char c)=>new(c,inverse?back:fore,inverse?fore:back,bold);
    void Clear(int y,int start,int end){for(int x=start;x<=end;x++)Cells[y,x]=Paint(' ');}
    void Scroll(int first,int last,int count,bool up){
        count=Math.Min(count,last-first+1);if(count<=0)return;
        for(int i=0;i<=last-first;i++){int y=up?first+i:last-i,source=up?y+count:y-count;
            if(source<first||source>last)Clear(y,0,W-1);else for(int x=0;x<W;x++)Cells[y,x]=Cells[source,x];}
    }
    void Down(){if(Y==bottom)Scroll(top,bottom,1,true);else Y=Math.Min(H-1,Y+1);}
    internal void Feed(string data){foreach(char c in data){
        if(state==3||state==4){state=c=='\a'||(state==4&&c=='\\')?0:c=='\x1b'?4:3;continue;}
        if(c=='\x1b'){state=1;continue;}
        if(state==5){state=0;continue;}
        if(state==1){state=0;switch(c){case '[':command.Clear();state=2;break;case ']':case 'P':case '_':case '^':state=3;break;
            case '(':case ')':state=5;break;case '7':savedX=X;savedY=Y;break;case '8':X=savedX;Y=savedY;Clamp();break;
            case 'D':Down();break;case 'M':if(Y==top)Scroll(top,bottom,1,false);else Y=Math.Max(0,Y-1);break;}continue;}
        if(state==2){if(c>='@'&&c<='~'){Csi(c,command.ToString());state=0;}else if(command.Length<256)command.Append(c);continue;}
        switch(c){case '\r':X=0;break;case '\n':Down();break;case '\b':X=Math.Max(0,X-1);break;case '\t':X=Math.Min(W-1,(X/8+1)*8);break;
            default:if(c<' ')continue;if(pending&&wrap){X=0;Down();}Cells[Y,X]=Paint(c);pending=X==W-1;if(!pending)X++;continue;}pending=false;
    }}
    void Csi(char c,string raw){
        bool priv=raw.StartsWith('?');
        var p=raw.TrimStart('?').Split(';').Select(s=>int.TryParse(s,out var i)?Math.Clamp(i,0,65535):0).ToArray();
        int a=p[0],n=Math.Max(1,a);
        if(c!='m')pending=false;
        switch(c){case 'A':Y-=n;break;case 'B':Y+=n;break;case 'C':X+=n;break;case 'D':X-=n;break;
        case 'E':Y+=n;X=0;break;case 'F':Y-=n;X=0;break;case 'G':X=n-1;break;case 'd':Y=n-1;break;
        case 'H':case 'f':Y=n-1;X=Math.Max(0,p.ElementAtOrDefault(1)-1);break;
        case 'J':for(int y=0;y<H;y++){if(a==2||a==0&&y>=Y||a==1&&y<=Y)Clear(y,a==0&&y==Y?X:0,a==1&&y==Y?X:W-1);}break;
        case 'K':Clear(Y,a==0?X:0,a==1?X:W-1);break;case 'X':Clear(Y,X,Math.Min(W-1,X+n-1));break;
        case '@':for(int x=W-1;x>=X;x--)Cells[Y,x]=x-n>=X?Cells[Y,x-n]:Paint(' ');break;
        case 'P':for(int x=X;x<W;x++)Cells[Y,x]=x+n<W?Cells[Y,x+n]:Paint(' ');break;
        case 'S':case 'T':Scroll(top,bottom,n,c=='S');break;
        case 'L':case 'M':if(Y>=top&&Y<=bottom)Scroll(Y,bottom,n,c=='M');break;
        case 'r':int last=p.ElementAtOrDefault(1);if(n<(last==0?H:last)&&last<=H){top=n-1;bottom=last==0?H-1:last-1;X=Y=0;}break;
        case 's':savedX=X;savedY=Y;break;case 'u':X=savedX;Y=savedY;break;
        case 'n':if(a==6)Reply?.Invoke($"\x1b[{Y+1};{X+1}R");break;
        case 'c':Reply?.Invoke("\x1b[?1;2c");break;
        case 'm':for(int i=0;i<p.Length;i++){int v=p[i];switch(v){case 0:fore=Text;back=Background;bold=inverse=false;break;
            case 1:bold=true;break;case 22:bold=false;break;case 7:inverse=true;break;case 27:inverse=false;break;
            case 39:fore=Text;break;case 49:back=Background;break;
            case >=30 and <=37:fore=Colors[v-30];break;case >=40 and <=47:back=Colors[v-40];break;
            case >=90 and <=97:fore=Colors[v-82];break;case >=100 and <=107:back=Colors[v-92];break;
            case 38:case 48:int color;
                if(i+4<p.Length&&p[i+1]==2){color=(p[i+2]&255)<<16|(p[i+3]&255)<<8|(p[i+4]&255);i+=4;}
                else if(i+2<p.Length&&p[i+1]==5){int k=Math.Min(255,p[i+2]);i+=2;int Level(int z)=>z==0?0:55+40*z;
                    color=k<16?Colors[k]:k>=232?(8+10*(k-232))*0x10101:(Level((k-16)/36)<<16)|(Level((k-16)/6%6)<<8)|Level((k-16)%6);}
                else break;if(v==38)fore=color;else back=color;break;}}break;
        case 'h':case 'l':if(priv)foreach(int mode in p){bool on=c=='h';switch(mode){case 1:ApplicationCursor=on;break;case 7:wrap=on;break;case 25:Visible=on;break;case 2004:BracketedPaste=on;break;
            case 1049:case 47:case 1047:if(on&&primary==null){primary=Cells;mainX=X;mainY=Y;Cells=new Cell[H,W];X=Y=0;}else if(!on&&primary!=null){Cells=primary;primary=null;X=mainX;Y=mainY;}break;}}break;}
        Clamp();
    }
}
