using System.Windows;
using System.Windows.Media;

namespace FluxShell.Desktop.Controls;

internal sealed class Sparkline : FrameworkElement
{
    double[] values = [];
    Color color = Color.FromRgb(0x34, 0xD9, 0xA0);
    double fixedMaximum;

    public double Maximum { get => fixedMaximum; set { fixedMaximum = value; InvalidateVisual(); } }
    public Color LineColor { get => color; set { color = value; InvalidateVisual(); } }

    public void SetValues(IEnumerable<double> samples, int maxPoints = 60)
    {
        values = samples.Where(v => !double.IsNaN(v) && !double.IsInfinity(v)).TakeLast(maxPoints).ToArray();
        InvalidateVisual();
    }

    protected override void OnRender(DrawingContext dc)
    {
        double w = ActualWidth, h = ActualHeight;
        if (w <= 0 || h <= 0) return;
        dc.DrawRoundedRectangle(new SolidColorBrush(Color.FromRgb(15, 20, 22)), new Pen(new SolidColorBrush(Color.FromRgb(35, 43, 47)), 1), new Rect(0, 0, w, h), 8, 8);
        var gridPen = new Pen(new SolidColorBrush(Color.FromRgb(30, 38, 41)), 1);
        for (int i = 1; i <= 3; i++)
        {
            double y = h * i / 4;
            dc.DrawLine(gridPen, new Point(8, y), new Point(w - 8, y));
        }
        if (values.Length < 2)
        {
            var ft = new FormattedText(values.Length == 1 ? "…" : "—", System.Globalization.CultureInfo.InvariantCulture, FlowDirection.LeftToRight,
                new Typeface("Segoe UI"), 11, new SolidColorBrush(Color.FromRgb(107, 120, 116)), 1.0);
            dc.DrawText(ft, new Point((w - ft.Width) / 2, (h - ft.Height) / 2));
            return;
        }
        double max = fixedMaximum > 0 ? fixedMaximum : Math.Max(1, values.Max() * 1.15);
        var geometry = new StreamGeometry();
        using (var ctx = geometry.Open())
        {
            double stepX = (w - 16) / Math.Max(1, values.Length - 1);
            for (int i = 0; i < values.Length; i++)
            {
                double x = 8 + i * stepX;
                double y = h - 8 - Math.Clamp(values[i] / max, 0, 1) * (h - 16);
                if (i == 0) ctx.BeginFigure(new Point(x, y), false, false);
                else ctx.LineTo(new Point(x, y), true, true);
            }
        }
        geometry.Freeze();
        var brush = new SolidColorBrush(color);
        dc.DrawGeometry(null, new Pen(brush, 2) { LineJoin = PenLineJoin.Round }, geometry);
        var lastX = 8 + (values.Length - 1) * ((w - 16) / Math.Max(1, values.Length - 1));
        var lastY = h - 8 - Math.Clamp(values[^1] / max, 0, 1) * (h - 16);
        dc.DrawEllipse(brush, null, new Point(lastX, lastY), 3, 3);
    }
}
