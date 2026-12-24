using System.Drawing.Drawing2D;

namespace CozyTing;

internal static class Theme
{
    public static Color Canvas=Color.FromArgb(244,246,250), Primary=Color.FromArgb(15,23,42),
        Secondary=Color.FromArgb(71,85,105), Muted=Color.FromArgb(100,116,139),
        Blue=Color.FromArgb(37,99,235), Soft=Color.FromArgb(235,243,255),
        Edge=Color.FromArgb(221,228,237), Green=Color.FromArgb(8,122,85),
        Danger=Color.FromArgb(185,57,39), White=Color.White;
    public static Font Face(float pt=10,bool bold=false)=> new("Microsoft YaHei UI",pt,bold?FontStyle.Bold:FontStyle.Regular);
    public static GraphicsPath Shape(Rectangle bounds,int r)
    {
        var g=new GraphicsPath();
        int d=r*2;
        g.AddArc(bounds.Left,bounds.Top,d,d,180,90);
        g.AddArc(bounds.Right-d,bounds.Top,d,d,270,90);
        g.AddArc(bounds.Right-d,bounds.Bottom-d,d,d,0,90);
        g.AddArc(bounds.Left,bounds.Bottom-d,d,d,90,90);
        g.CloseFigure();
        return g;
    }
    public static void Box(Control c,Graphics g,Color fill,Color line,int radius=12)
    {
        g.SmoothingMode=SmoothingMode.AntiAlias;
        using var path=Shape(new Rectangle(0,0,c.Width-1,c.Height-1),radius*c.DeviceDpi/96);
        using var pen=new Pen(line);
        using var brush=new SolidBrush(fill);
        g.FillPath(brush,path); g.DrawPath(pen,path);
    }
}
internal sealed class Card : Panel
{
    public Card() { DoubleBuffered=true; BackColor=Color.White; }
    protected override void OnPaint(PaintEventArgs e)
    {
        e.Graphics.Clear(Parent?.BackColor??Theme.Canvas);
        Theme.Box(this,e.Graphics,BackColor,Theme.Edge,15);
    }
}
internal sealed class ActionButton : Button
{
    bool hover;
    public Color Background=Theme.White, Border=Theme.Edge;
    public ActionButton()
    {
        SetStyle(ControlStyles.UserPaint|ControlStyles.OptimizedDoubleBuffer|ControlStyles.ResizeRedraw,true);
        Cursor=Cursors.Hand;
        ForeColor=Theme.Blue;
        FlatStyle=FlatStyle.Flat;
        FlatAppearance.BorderSize=0;
        UseVisualStyleBackColor=false;
    }
    public void Style(Color bg,Color fg,Color border)
    {
        Background=bg; ForeColor=fg; Border=border; Invalidate();
    }
    protected override void OnMouseEnter(EventArgs e){base.OnMouseEnter(e); hover=true; Invalidate();}
    protected override void OnMouseLeave(EventArgs e){base.OnMouseLeave(e); hover=false; Invalidate();}
    protected override void OnPaint(PaintEventArgs e)
    {
        e.Graphics.Clear(Parent?.BackColor??Theme.Canvas);
        var fill=!Enabled?Theme.Canvas:hover?(Background==Theme.Blue?Color.FromArgb(30,78,193):Theme.Soft):Background;
        Theme.Box(this,e.Graphics,fill,Focused && ShowFocusCues?Theme.Blue:Border,9);
        TextRenderer.DrawText(e.Graphics,Text,Font,ClientRectangle,Enabled?ForeColor:Theme.Muted,
            TextFormatFlags.HorizontalCenter|TextFormatFlags.VerticalCenter|TextFormatFlags.NoPrefix|TextFormatFlags.EndEllipsis);
    }
}
internal sealed class LevelBar : Control
{
    public float Signal;
    public LevelBar(){DoubleBuffered=true;AccessibleName=Words.Get("AudioLevel");}
    protected override void OnPaint(PaintEventArgs e)
    {
        e.Graphics.Clear(Theme.White);
        int gap=DeviceDpi*3/96;
        float level=Math.Clamp((float)Math.Sqrt(Signal)*1.65f,0,1);
        for(int i=0;i<36;i++){
            float step=Width/36f;
            using var b=new SolidBrush(i>=36*level?Theme.Edge:i>32?Color.DarkOrange:Theme.Blue);
            e.Graphics.FillRectangle(b,(int)(i*step),0,Math.Max(2,(int)step-gap),Height);
        }
    }
}
