using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace FluxShell.Desktop.Controls;

/// <summary>
/// Renders one of the original FluxShell mobile vector geometries (24x24 viewport)
/// with a consistent rounded stroke that scales with the control size and DPI.
/// </summary>
public sealed class FluxIcon : Control
{
    public static readonly DependencyProperty DataProperty = DependencyProperty.Register(
        nameof(Data), typeof(Geometry), typeof(FluxIcon),
        new FrameworkPropertyMetadata(null, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty StrokeThicknessProperty = DependencyProperty.Register(
        nameof(StrokeThickness), typeof(double), typeof(FluxIcon),
        new FrameworkPropertyMetadata(1.8, FrameworkPropertyMetadataOptions.AffectsRender));

    public Geometry? Data
    {
        get => (Geometry?)GetValue(DataProperty);
        set => SetValue(DataProperty, value);
    }

    public double StrokeThickness
    {
        get => (double)GetValue(StrokeThicknessProperty);
        set => SetValue(StrokeThicknessProperty, value);
    }

    public FluxIcon()
    {
        Focusable = false;
        IsHitTestVisible = false;
        Width = 18;
        Height = 18;
        SnapsToDevicePixels = true;
        UseLayoutRounding = true;
    }

    protected override void OnRender(DrawingContext dc)
    {
        var data = Data;
        var brush = Foreground;
        if (data is null || brush is null || ActualWidth <= 0 || ActualHeight <= 0)
        {
            return;
        }

        double size = Math.Min(ActualWidth, ActualHeight);
        double scale = size / 24.0;
        double offsetX = (ActualWidth - size) / 2.0;
        double offsetY = (ActualHeight - size) / 2.0;
        var pen = new Pen(brush, Math.Max(1.2, StrokeThickness))
        {
            StartLineCap = PenLineCap.Round,
            EndLineCap = PenLineCap.Round,
            LineJoin = PenLineJoin.Round
        };

        dc.PushTransform(new TranslateTransform(offsetX, offsetY));
        dc.PushTransform(new ScaleTransform(scale, scale));
        dc.DrawGeometry(null, pen, data);
        dc.Pop();
        dc.Pop();
    }
}
