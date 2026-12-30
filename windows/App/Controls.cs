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
    // WinForms edits and drop-downs recalculate their native height on handle,
    // font and monitor changes. Anchor rows to the measured vertical centre.
    public static void CenterRow(Control anchor,params Control[] peers){
        void Align(){
            if(anchor.IsDisposed)return;
            int middle=anchor.Top+anchor.Bottom;
            foreach(var part in peers){
                if(part.IsDisposed)continue;
                int top=(middle-part.Height+1)/2;
                if(part.Top!=top)part.Top=top;
            }
        }
        anchor.Parent!.Layout+=(_,_)=>Align();
        foreach(var peer in peers)peer.HandleCreated+=(_,_)=>Align();
        Align();
    }
    public static void ChoiceRow(Label caption,ComboBox box,int inset,Control? next=null){
        var parent=caption.Parent!;
        caption.TextAlign=ContentAlignment.MiddleLeft;
        // Align the label's text with the native field's inset text.
        caption.Padding=new Padding(0,0,0,2);
        CenterRow(caption,box);
        void Fit(){
            if(parent.IsDisposed || box.IsDisposed || caption.IsDisposed)return;
            int width=caption.PreferredWidth;
            int left=caption.Left+width+parent.LogicalToDeviceUnits(12);
            int right=(next?.Left??parent.ClientSize.Width)-parent.LogicalToDeviceUnits(inset);
            if(right-left<parent.LogicalToDeviceUnits(90))return;
            if(caption.Width!=width)caption.Width=width;
            if(box.Left!=left || box.Right!=right)
                box.SetBounds(left,box.Top,right-left,box.Height);
        }
        parent.Layout+=(_,_)=>Fit();
        caption.TextChanged+=(_,_)=>Fit();
        box.HandleCreated+=(_,_)=>Fit();
        Fit();
    }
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
    public static void Box(Control c,Graphics g,Color fill,Color line,int radius=12,int leftInset=0)
    {
        g.SmoothingMode=SmoothingMode.AntiAlias;
        using var path=Shape(new Rectangle(leftInset,0,c.Width-1-leftInset,c.Height-1),radius*c.DeviceDpi/96);
        using var pen=new Pen(line);
        using var brush=new SolidBrush(fill);
        g.FillPath(brush,path); g.DrawPath(pen,path);
    }
}
internal sealed class PopupBorder : ToolStripSystemRenderer
{
    public static void Round(Control view,int radius){
        using var shape=Theme.Shape(view.ClientRectangle,radius);
        view.Region=new Region(shape);
    }
    protected override void OnRenderToolStripBorder(ToolStripRenderEventArgs e){
        var strip=e.ToolStrip;
        var g=e.Graphics;
        g.SmoothingMode=SmoothingMode.AntiAlias;
        using var path=Theme.Shape(new Rectangle(0,0,strip.Width-1,strip.Height-1),strip.LogicalToDeviceUnits(11));
        using var pen=new Pen(Theme.Edge);
        g.DrawPath(pen,path);
    }
}

// AutoClose processes mouse-down before the launcher's Click. Only consume
// that press, so a subsequent click, keyboard opening or outside click works.
internal sealed class PopupAnchor
{
    bool dismissed;
    internal void Bind(Control button){
        button.MouseLeave+=(_,_)=>{if(!Over(button))dismissed=false;};
        button.MouseUp+=(_,_)=>dismissed=false;
        button.KeyDown+=(_,_)=>dismissed=false;
    }
    static bool Over(Control button)=>!button.IsDisposed && button.IsHandleCreated &&
        button.ClientRectangle.Contains(button.PointToClient(Cursor.Position));
    internal void Track(ToolStripDropDown menu,Control button){
        menu.Closing+=(_,e)=>Closing(e.CloseReason,Over(button) && (Control.MouseButtons&MouseButtons.Left)!=0);
    }
    internal void Closing(ToolStripDropDownCloseReason reason,bool onAnchor){
        dismissed=onAnchor && reason is ToolStripDropDownCloseReason.AppClicked or ToolStripDropDownCloseReason.AppFocusChange;
    }
    internal bool Consume(){
        bool prior=dismissed;
        dismissed=false;
        return prior;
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
    public bool GearLink { get; init; }
    public int CornerRadius { get; init; } = 9;
    public int VolumeStep { get; init; }
    public bool DropArrow { get; init; }
    public string MediaAction { get; private set; } = "";
    bool pressed, flashing;
    int flashId;
    public void SetMediaAction(string action, string label) {
        if (MediaAction == action && AccessibleName == label) return;
        MediaAction = action;
        AccessibleName = Text = label;
        flashing = false;
        Invalidate();
    }

    public async void FlashMediaKey() {
        int id = ++flashId;
        flashing = true;
        Invalidate();
        await Task.Delay(240);
        if (IsDisposed || id != flashId) return;
        flashing = false;
        Invalidate();
    }

    protected override void OnMouseDown(MouseEventArgs e) {
        if (MediaAction != "" && e.Button == MouseButtons.Left) { pressed = true; Invalidate(); }
        base.OnMouseDown(e);
    }
    protected override void OnMouseCaptureChanged(EventArgs e) {
        if (!Capture && pressed) { pressed = false; Invalidate(); }
        base.OnMouseCaptureChanged(e);
    }
    protected override void OnMouseUp(MouseEventArgs e) {
        pressed = false;
        base.OnMouseUp(e);
    }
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
        if(GearLink) { PaintGearLink(e.Graphics);return; }
        if(MediaAction != "") { PaintMediaKey(e.Graphics); return; }
        var fill=!Enabled?Theme.Canvas:hover?(Background==Theme.Blue?Color.FromArgb(30,78,193):Theme.Soft):Background;
        Theme.Box(this,e.Graphics,fill,Focused && ShowFocusCues?Theme.Blue:Border,CornerRadius);
        var ink=Enabled?ForeColor:Theme.Muted;
        if(VolumeStep!=0){PaintStep(e.Graphics,ink);return;}
        if(DropArrow){PaintDropCaption(e.Graphics,ink);return;}
        TextRenderer.DrawText(e.Graphics,Text,Font,ClientRectangle,ink,
            TextFormatFlags.HorizontalCenter|TextFormatFlags.VerticalCenter|TextFormatFlags.NoPrefix|TextFormatFlags.EndEllipsis);
    }
    // Font glyphs for + and − have different side bearings and baselines.
    // Draw both across the actual client midpoint, including fractional DPI.
    void PaintStep(Graphics g,Color ink){
        float x=(Width-1)*.5f,y=(Height-1)*.5f;
        float arm=Math.Min(Width,Height)*.175f;
        using var pen=new Pen(ink,Math.Max(1.5f,Math.Min(Width,Height)*.068f)){
            StartCap=LineCap.Round,EndCap=LineCap.Round};
        g.SmoothingMode=SmoothingMode.AntiAlias;
        g.DrawLine(pen,x-arm,y,x+arm,y);
        if(VolumeStep>0)g.DrawLine(pen,x,y-arm,x,y+arm);
    }
    void PaintDropCaption(Graphics g,Color ink){
        const TextFormatFlags flags=TextFormatFlags.NoPadding|TextFormatFlags.NoPrefix|
            TextFormatFlags.SingleLine|TextFormatFlags.VerticalCenter;
        int gap=LogicalToDeviceUnits(6),arrow=LogicalToDeviceUnits(8);
        int width=TextRenderer.MeasureText(g,Text,Font,new Size(int.MaxValue,Height),flags).Width;
        int left=(Width-width-gap-arrow)/2;
        TextRenderer.DrawText(g,Text,Font,new Rectangle(left,0,width+1,Height),ink,flags);
        var x=left+width+gap;
        var y=(Height-1)*.5f;
        float h=arrow*.22f;
        using var pen=new Pen(ink,Math.Max(1.3f,1.4f*DeviceDpi/96f)){
            StartCap=LineCap.Round,EndCap=LineCap.Round,LineJoin=LineJoin.Round};
        g.SmoothingMode=SmoothingMode.AntiAlias;
        g.DrawLines(pen,new PointF[]{new(x,y-h),new(x+arrow*.5f,y+h),new(x+arrow,y-h)});
    }
    void PaintMediaKey(Graphics g)
    {
        bool down = Enabled && (pressed || flashing);
        bool primary = Enabled && MediaAction == "pause";
        bool accent = Enabled && (hover || MediaAction == "play");
        var fill = primary && (down || hover) ? Color.FromArgb(30,78,193)
            : primary || down ? Theme.Blue
            : accent && hover && MediaAction == "play" ? Color.FromArgb(217,232,255)
            : accent ? Theme.Soft : Theme.Canvas;
        var ink = !Enabled ? Color.FromArgb(157,169,187) : primary || down ? Theme.White
            : accent ? Theme.Blue : Theme.Secondary;
        Theme.Box(this, g, fill, Focused && ShowFocusCues ? Theme.Primary : fill, 9);
        var state = g.Save();
        g.SmoothingMode = SmoothingMode.AntiAlias;
        float size = Math.Min(24 * DeviceDpi / 96f, Math.Min(Width, Height) * .8f);
        g.TranslateTransform((Width-size)/2f,(Height-size)/2f);
        g.ScaleTransform(size/24f,size/24f);
        using var brush = new SolidBrush(ink);
        void Triangle(float x, float end) => g.FillPolygon(brush,
            new PointF[]{new(x,5.2f),new(end,12),new(x,18.8f)});
        switch (MediaAction) {
            case "prev": Triangle(17.5f,9); g.FillRectangle(brush,6,5.5f,2.25f,13); break;
            case "next": Triangle(6.5f,15); g.FillRectangle(brush,15.75f,5.5f,2.25f,13); break;
            case "play": Triangle(7.5f,19.2f); break;
            case "pause":
                g.FillRectangle(brush,6,5,4,14);
                g.FillRectangle(brush,14,5,4,14);
                break;
            default:
                Triangle(3,12.5f);
                g.FillRectangle(brush,14,5.5f,2.5f,13);
                g.FillRectangle(brush,19,5.5f,2.5f,13);
                break;
        }
        g.Restore(state);
    }
    void PaintGearLink(Graphics g)
    {
        var ink=Enabled?ForeColor:Theme.Muted;
        var flags=TextFormatFlags.NoPrefix|TextFormatFlags.NoPadding|TextFormatFlags.SingleLine|
            TextFormatFlags.VerticalCenter|TextFormatFlags.EndEllipsis;
        var scale=DeviceDpi/96f;
        int size=(int)Math.Round(14*scale),gap=(int)Math.Round(5*scale);
        // Keep the gear and caption anchored; only trim the leading edge of the highlight.
        int textWidth=TextRenderer.MeasureText(g,Text,Font,new Size(int.MaxValue,Height),
            TextFormatFlags.SingleLine|TextFormatFlags.NoPrefix|TextFormatFlags.NoPadding).Width;
        int content=size+gap+textWidth;
        int left=Math.Clamp(Width-content-(int)Math.Round(6*scale),2,(int)Math.Round(40*scale));
        if(Enabled && (hover || (Focused && ShowFocusCues))){
            var fill=hover?Theme.Soft:Theme.White;
            int right=Math.Max(0,Width-left-content);
            Theme.Box(this,g,fill,Focused && ShowFocusCues?Theme.Blue:fill,7,Math.Max(0,left-right+1));
        }
        var state=g.Save();
        g.SmoothingMode=SmoothingMode.AntiAlias;
        g.TranslateTransform(left+size/2f,Height/2f);
        g.ScaleTransform(size/16f,size/16f);
        using var pen=new Pen(ink,1.35f){LineJoin=LineJoin.Round};
        var edge=new PointF[32];
        for(int i=0;i<edge.Length;i++){
            float angle=i*MathF.PI/16f;
            float r=i%4==1 || i%4==2?7.1f:5.45f;
            edge[i]=new PointF(r*MathF.Cos(angle),r*MathF.Sin(angle));
        }
        g.DrawPolygon(pen,edge);
        g.DrawEllipse(pen,-2.25f,-2.25f,4.5f,4.5f);
        g.Restore(state);
        var x=left+size+gap;
        TextRenderer.DrawText(g,Text,Font,new Rectangle(x,0,Math.Max(1,Width-x),Height),ink,flags);
    }
}
// Read-only status, with a drawn divider so the font need not contain a full-width bar.
internal sealed class RouteBadge : Button
{
    const TextFormatFlags Measure=TextFormatFlags.NoPrefix|TextFormatFlags.NoPadding|TextFormatFlags.SingleLine;
    string source="",caption="";
    int measuredDpi,sourceWidth;
    public int IdealWidth { get; private set; }
    int Dip(int n)=>(int)Math.Round(n*DeviceDpi/96d);
    public RouteBadge(){
        DoubleBuffered=true;
        SetStyle(ControlStyles.ResizeRedraw,true);
        Font=Theme.Face(9);
        TabStop=true;
        AccessibleRole=AccessibleRole.ButtonDropDown;
        Cursor=Cursors.Hand;
        SetStyle(ControlStyles.UserPaint,true);
        UseVisualStyleBackColor=false;
    }
    bool over;
    protected override void OnMouseEnter(EventArgs e){base.OnMouseEnter(e);over=true;Invalidate();}
    protected override void OnMouseLeave(EventArgs e){base.OnMouseLeave(e);over=false;Invalidate();}
    protected override void OnKeyDown(KeyEventArgs e){
        if(e.KeyCode==Keys.Down || e.KeyCode==Keys.F4){
            e.Handled=e.SuppressKeyPress=true;
            PerformClick();
            return;
        }
        base.OnKeyDown(e);
    }
    public void Set(string label,string detail,Color ink) {
        if(source==label && caption==detail && ForeColor==ink && measuredDpi==DeviceDpi)return;
        source=label;caption=detail;ForeColor=ink;
        measuredDpi=DeviceDpi;
        int WidthOf(string s)=>TextRenderer.MeasureText(s,Font,new Size(int.MaxValue,Height),Measure).Width;
        sourceWidth=WidthOf(label);
        IdealWidth=sourceWidth+WidthOf(detail)+2*(Dip(8)+Dip(6))+Dip(12)+1;
        Text=AccessibleName=label+" | "+detail;
        Invalidate();
    }
    protected override void OnPaint(PaintEventArgs e){
        var g=e.Graphics;
        g.Clear(Parent?.BackColor??Theme.Canvas);
        var fill=ForeColor==Theme.Green?Color.FromArgb(221,245,235):
            ForeColor==Theme.Blue?Color.FromArgb(226,237,255):
            ForeColor==Theme.Danger?Color.FromArgb(255,231,227):Color.FromArgb(230,235,242);
        Theme.Box(this,g,fill,over || (Focused && ShowFocusCues)?ForeColor:fill,6);
        int inset=Dip(8),gap=Dip(6),bar=inset+sourceWidth+gap,x=bar+1+gap;
        using var line=new Pen(Color.FromArgb(85,ForeColor));
        g.DrawLine(line,bar,Dip(6),bar,Height-Dip(6)-1);
        const TextFormatFlags draw=Measure|TextFormatFlags.VerticalCenter|TextFormatFlags.EndEllipsis;
        TextRenderer.DrawText(g,source,Font,new Rectangle(inset,0,sourceWidth+1,Height),ForeColor,draw);
        int arrow=Width-inset-Dip(3),mid=Height/2;
        TextRenderer.DrawText(g,caption,Font,new Rectangle(x,0,Math.Max(1,Width-x-inset-Dip(12)+1),Height),ForeColor,draw);
        using var caret=new Pen(ForeColor,Math.Max(1f,DeviceDpi/84f));
        g.DrawLines(caret,new Point[]{new(arrow-Dip(3),mid-Dip(1)),new(arrow,mid+Dip(2)),new(arrow+Dip(3),mid-Dip(1))});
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
