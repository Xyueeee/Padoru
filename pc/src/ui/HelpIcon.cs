using System.IO;
using System.Linq;
using System.Windows;
using System.Windows.Data;
using System.Windows.Documents;
using System.Windows.Media;
using System.Windows.Shapes;
using System.Xml.Linq;

namespace Padoru
{
    /// <summary>An icon of the phone app in the middle of a text, drawn from the same file as there.</summary>
    static class HelpIcon
    {
        const double Side = 18, FileSide = 24;

        public static InlineUIContainer Of(string name)
        {
            XNamespace android = "http://schemas.android.com/apk/res/android";
            var shape = new GeometryGroup();
            using (Stream file = typeof(HelpIcon).Assembly.GetManifestResourceStream("ic_" + name + ".xml"))
                foreach (string path in XDocument.Load(file).Descendants("path").Select(p => (string)p.Attribute(android + "pathData"))) shape.Children.Add(Geometry.Parse(path));
            shape.Transform = new ScaleTransform(Side / FileSide, Side / FileSide);
            var icon = new System.Windows.Shapes.Path
            {
                Data = shape, Width = Side, Height = Side, StrokeThickness = 1.5, StrokeLineJoin = PenLineJoin.Round, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round
            };
            icon.SetResourceReference(Shape.StrokeProperty, "Text");
            return new InlineUIContainer(icon) { BaselineAlignment = BaselineAlignment.Center };
        }
    }
}
