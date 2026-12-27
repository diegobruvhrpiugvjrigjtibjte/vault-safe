using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Markup;
using System.Windows.Media;
using System.Windows.Media.Animation;
using System.Windows.Shapes;
using IOPath = System.IO.Path;
using Path = System.Windows.Shapes.Path;

namespace VaultSafe.Setup
{
    public static class Program
    {
        [STAThread]
        public static int Main(string[] args)
        {
            bool uninstall = args.Any(a => a.Equals("/uninstall", StringComparison.OrdinalIgnoreCase));
            bool silent = args.Any(a => a.Equals("/S", StringComparison.Ordinal));
            if (args.Any(a => a.Equals("/en", StringComparison.OrdinalIgnoreCase))) Text.It = false;
            if (args.Any(a => a.Equals("/it", StringComparison.OrdinalIgnoreCase))) Text.It = true;
            // come negli altri installatori, /D= è l'ultimo argomento e può contenere spazi senza virgolette
            int di = Array.FindIndex(args, a => a.StartsWith("/D=", StringComparison.OrdinalIgnoreCase));
            string dirArg = di >= 0 ? string.Join(" ", args.Skip(di)).Substring(3).Trim().Trim('"') : null;
            if (di >= 0) args = args.Take(di).ToArray();

            if (silent)
            {
                try
                {
                    if (uninstall)
                    {
                        var ex = Installer.FindExisting();
                        string dir = ex?.Dir ?? System.IO.Path.GetDirectoryName(Installer.SelfPath);
                        Installer.Uninstall(dir, (p, s) => { });
                        Installer.ScheduleSelfDelete(dir);
                    }
                    else
                    {
                        var o = new Installer.Options
                        {
                            Dir = dirArg ?? Installer.FindExisting()?.Dir ?? Installer.DefaultDir,
                            Desktop = !Has(args, "/nodesktop"), Associate = !Has(args, "/noassoc"),
                        };
                        Installer.CloseApp(o.Dir);
                        Installer.Install(o, (p, s) => { });
                    }
                    return 0;
                }
                catch { return 1; }
            }

            var app = new Application { ShutdownMode = ShutdownMode.OnMainWindowClose };
            var w = new SetupWindow(uninstall, dirArg);
            // solo per screenshot e documentazione: mostra una pagina senza fare nulla
            var preview = args.FirstOrDefault(a => a.StartsWith("/preview=", StringComparison.OrdinalIgnoreCase))?.Substring(9);
            if (preview != null) w.Preview(preview);
            return app.Run(w);
        }

        static bool Has(string[] args, string flag) => args.Any(a => a.Equals(flag, StringComparison.OrdinalIgnoreCase));
    }

    public sealed class SetupWindow : Window
    {
        // colours of Vault Safe
        static readonly Brush Ink = Hex("#14162A"), Bg = Hex("#FFFFFF"), Soft = Hex("#F6F7F9"), Line = Hex("#E2E6EC"), LineStrong = Hex("#CFD5DF"),
            Text1 = Hex("#0B1220"), Muted = Hex("#566074"), Accent = Hex("#5B5BF0"), AccentDark = Hex("#4646D8"), AccentSoft = Hex("#EEEEFE"),
            Ok = Hex("#15803D"), OkSoft = Hex("#ECF8F0"), Bad = Hex("#B91C1C"), BadSoft = Hex("#FDEEEE"), SideText = Hex("#DCDDF8"), SideMuted = Hex("#9A9CBE");
        static Brush Hex(string h) { var b = (SolidColorBrush)new BrushConverter().ConvertFromString(h); b.Freeze(); return b; }

        readonly bool _uninstall;
        readonly Grid _content = new Grid();
        readonly StackPanel _steps = new StackPanel { Margin = new Thickness(0, 34, 0, 0) };
        readonly Installer.Options _opt = new Installer.Options();
        readonly Installer.Existing _existing;
        bool _busy;

        public SetupWindow(bool uninstall, string dirArg)
        {
            _uninstall = uninstall;
            _existing = Installer.FindExisting();
            if (dirArg != null) _opt.Dir = dirArg; else if (_existing != null) _opt.Dir = _existing.Dir;

            Title = uninstall ? Text.T("u.title") : Text.T("w.title");
            Width = 800; Height = 548; ResizeMode = ResizeMode.NoResize; WindowStyle = WindowStyle.None;
            WindowStartupLocation = WindowStartupLocation.CenterScreen; Background = Bg; UseLayoutRounding = true;
            FontFamily = new FontFamily("Segoe UI Variable Text, Segoe UI"); FontSize = 14; Foreground = Text1;
            TextOptions.SetTextFormattingMode(this, TextFormattingMode.Display);
            try { Icon = System.Windows.Media.Imaging.BitmapFrame.Create(new Uri("pack://application:,,,/VaultSafe.ico")); } catch { }
            Resources = (ResourceDictionary)XamlReader.Parse(StylesXaml);

            BuildChrome();

            SourceInitialized += (_, _) =>
            {
                // angoli arrotondati e ombra di Windows 11 anche senza la barra del titolo
                var hwnd = new WindowInteropHelper(this).Handle;
                int round = 2; DwmSetWindowAttribute(hwnd, 33, ref round, 4);
            };
            KeyDown += (_, e) => { if (e.Key == Key.Escape && !_busy) Close(); };
            Closing += (_, e) => { if (_busy) e.Cancel = true; };

            if (uninstall) ShowUninstall(); else ShowWelcome();
        }

        Action _redraw;
        StackPanel _langBar;

        /// <summary>Colonna di sinistra, area dei contenuti, selettore della lingua e pulsante di chiusura.</summary>
        void BuildChrome()
        {
            (_content.Parent as Panel)?.Children.Remove(_content);
            var root = new Grid();
            root.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(262) });
            root.ColumnDefinitions.Add(new ColumnDefinition());
            root.Children.Add(Side());
            var right = new Grid { Background = Bg };
            right.MouseLeftButtonDown += (_, e) => { if (e.ButtonState == MouseButtonState.Pressed) try { DragMove(); } catch { } };
            Grid.SetColumn(right, 1);
            var close = new Button { Content = "", FontFamily = new FontFamily("Segoe Fluent Icons, Segoe MDL2 Assets"), FontSize = 10, Width = 46, Height = 34, HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Top, Style = (Style)Resources["Close"], ToolTip = Text.T("b.close") };
            close.Click += (_, _) => { if (!_busy) Close(); };
            right.Children.Add(_content);
            right.Children.Add(close);
            right.Children.Add(LangBar());
            root.Children.Add(right);
            Content = root;
        }

        /// <summary>Selettore EN | IT in alto: l'installatore parte in inglese.</summary>
        UIElement LangBar()
        {
            var border = new Border { CornerRadius = new CornerRadius(8), Background = Soft, BorderBrush = Line, BorderThickness = new Thickness(1), Padding = new Thickness(2), HorizontalAlignment = HorizontalAlignment.Right, VerticalAlignment = VerticalAlignment.Top, Margin = new Thickness(0, 8, 54, 0) };
            _langBar = new StackPanel { Orientation = Orientation.Horizontal };
            foreach (var (code, it) in new[] { ("EN", false), ("IT", true) })
            {
                var rb = new RadioButton { Content = code, GroupName = "lang", IsChecked = Text.It == it, Style = (Style)Resources["Seg"], ToolTip = it ? "Italiano" : "English" };
                System.Windows.Automation.AutomationProperties.SetName(rb, it ? "Italiano" : "English");
                rb.Checked += (_, _) =>
                {
                    if (Text.It == it) return;
                    Text.It = it;
                    Title = _uninstall ? Text.T("u.title") : Text.T("w.title");
                    BuildChrome();
                    _redraw?.Invoke();
                };
                _langBar.Children.Add(rb);
            }
            _langBar.IsEnabled = !_busy;
            border.Child = _langBar;
            return border;
        }

        [DllImport("dwmapi.dll")] static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int value, int size);

        // ------------------------------------------------------------------ colonna di sinistra
        UIElement Side()
        {
            var side = new Grid { Background = Ink };
            side.MouseLeftButtonDown += (_, e) => { if (e.ButtonState == MouseButtonState.Pressed) try { DragMove(); } catch { } };
            var sp = new StackPanel { Margin = new Thickness(30, 34, 26, 0) };
            sp.Children.Add(Logo(52));
            sp.Children.Add(new TextBlock { Text = "Vault Safe", FontSize = 21, FontWeight = FontWeights.Bold, Foreground = Brushes.White, Margin = new Thickness(0, 18, 0, 0) });
            sp.Children.Add(new TextBlock { Text = (Text.It ? "Versione " : "Version ") + Installer.Version + (Text.It ? " per Windows" : " for Windows"), FontSize = 12.5, Foreground = SideMuted, Margin = new Thickness(0, 3, 0, 0) });
            sp.Children.Add(new TextBlock { Text = Text.T("side.tag"), FontSize = 13.5, Foreground = SideText, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 16, 0, 0), LineHeight = 20 });
            (_steps.Parent as Panel)?.Children.Remove(_steps);
            sp.Children.Add(_steps);
            side.Children.Add(sp);
            var foot = new TextBlock { Text = Text.T("side.free"), FontSize = 12, Foreground = SideMuted, Margin = new Thickness(30, 0, 20, 24), VerticalAlignment = VerticalAlignment.Bottom, TextWrapping = TextWrapping.Wrap };
            side.Children.Add(foot);
            return side;
        }

        int _stepNow;
        void Steps(int current)
        {
            _stepNow = current;
            _steps.Children.Clear();
            var names = _uninstall ? new[] { Text.T("side.u1"), Text.T("side.u2"), Text.T("side.s3") } : new[] { Text.T("side.s1"), Text.T("side.s2"), Text.T("side.s3") };
            for (int i = 0; i < names.Length; i++)
            {
                bool done = i < current, on = i == current;
                var row = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 14) };
                var dot = new Grid { Width = 24, Height = 24, Margin = new Thickness(0, 0, 12, 0) };
                dot.Children.Add(new Ellipse { Fill = done || on ? Accent : Brushes.Transparent, Stroke = done || on ? Accent : Hex("#3A4660"), StrokeThickness = 1.5 });
                dot.Children.Add(done
                    ? (UIElement)new Path { Data = Geometry.Parse("M7 12.5l3.2 3.2L17 9"), Stroke = Brushes.White, StrokeThickness = 2, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, StrokeLineJoin = PenLineJoin.Round }
                    : new TextBlock { Text = (i + 1).ToString(), FontSize = 12, FontWeight = FontWeights.Bold, Foreground = on ? Brushes.White : SideMuted, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center });
                row.Children.Add(dot);
                row.Children.Add(new TextBlock { Text = names[i], FontSize = 14, FontWeight = on ? FontWeights.SemiBold : FontWeights.Normal, Foreground = on ? Brushes.White : done ? SideText : SideMuted, VerticalAlignment = VerticalAlignment.Center });
                _steps.Children.Add(row);
            }
        }

        static FrameworkElement Logo(double size)
        {
            // the same drawing as src/ui/logo.svg, white door on the dark side
            var c = new Canvas { Width = 80, Height = 80 };
            c.Children.Add(new Rectangle { Width = 80, Height = 80, RadiusX = 18, RadiusY = 18, Fill = Brushes.White });
            void P(string d, double w) => c.Children.Add(new Path { Data = Geometry.Parse(d), RenderTransform = new TranslateTransform(-12, -16), Stroke = Ink, StrokeThickness = w, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round });
            void F(string d) => c.Children.Add(new Path { Data = Geometry.Parse(d), RenderTransform = new TranslateTransform(-12, -16), Fill = Ink });
            P("M37 31h34a6 6 0 0 1 6 6v34a6 6 0 0 1-6 6H37a6 6 0 0 1-6-6V37a6 6 0 0 1 6-6z", 4);
            P("M42 54a10 10 0 1 0 20 0a10 10 0 1 0-20 0z", 3.5);
            P("M52 39.5V42M52 66v2.5M37.5 54H40M64 54h2.5", 2.5);
            P("M71 47v14", 4);
            F("M27 39h4v7h-4zM27 62h4v7h-4zM38 77h7v4h-7zM63 77h7v4h-7z");
            F("M49.5 54a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0z");
            return new Viewbox { Width = size, Height = size, Child = c, HorizontalAlignment = HorizontalAlignment.Left };
        }

        // ------------------------------------------------------------------ pagine
        void Page(UIElement body, params Button[] buttons)
        {
            _content.Children.Clear();
            var grid = new Grid { Margin = new Thickness(40, 40, 40, 28) };
            grid.RowDefinitions.Add(new RowDefinition());
            grid.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            grid.Children.Add(body);
            var bar = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right };
            foreach (var b in buttons) bar.Children.Add(b);
            Grid.SetRow(bar, 1); grid.Children.Add(bar);
            _content.Children.Add(grid);
            // entrata morbida
            var tt = new TranslateTransform(12, 0); grid.RenderTransform = tt;
            var dur = new Duration(TimeSpan.FromMilliseconds(240)); var ease = new CubicEase { EasingMode = EasingMode.EaseOut };
            grid.BeginAnimation(OpacityProperty, new DoubleAnimation(0, 1, dur) { EasingFunction = ease });
            tt.BeginAnimation(TranslateTransform.XProperty, new DoubleAnimation(12, 0, dur) { EasingFunction = ease });
            var primary = buttons.LastOrDefault();
            if (primary != null) Dispatcher.BeginInvoke(new Action(() => primary.Focus()), System.Windows.Threading.DispatcherPriority.Input);
        }

        static TextBlock H(string s) => new TextBlock { Text = s, FontSize = 26, FontWeight = FontWeights.Bold, Foreground = Text1, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 0, 0, 10), FontFamily = new FontFamily("Segoe UI Variable Display, Segoe UI") };
        static TextBlock P(string s, double size = 14, Brush color = null, Thickness? m = null) => new TextBlock { Text = s, FontSize = size, Foreground = color ?? Muted, TextWrapping = TextWrapping.Wrap, LineHeight = size * 1.5, Margin = m ?? new Thickness(0) };

        Button Btn(string text, bool primary, Action click)
        {
            var b = new Button { Content = text, Style = (Style)Resources[primary ? "Primary" : "Secondary"], Margin = new Thickness(10, 0, 0, 0), MinWidth = primary ? 140 : 100 };
            b.Click += (_, _) => click();
            return b;
        }

        CheckBox Check(string text, bool on, Action<bool> changed)
        {
            var c = new CheckBox { Content = text, IsChecked = on, Style = (Style)Resources["Check"], Margin = new Thickness(0, 0, 0, 12) };
            c.Checked += (_, _) => changed(true); c.Unchecked += (_, _) => changed(false);
            return c;
        }

        // 1. benvenuto e opzioni
        void ShowWelcome()
        {
            _redraw = ShowWelcome;
            Steps(0);
            bool upgrade = _existing != null;
            var sp = new StackPanel();
            sp.Children.Add(H(upgrade ? Text.T("w.title.up") : Text.T("w.title")));
            sp.Children.Add(P(upgrade ? Text.T("w.lead.up", _existing.Version, Installer.Version) : Text.T("w.lead"), 14, null, new Thickness(0, 0, 0, 22)));

            sp.Children.Add(new TextBlock { Text = Text.T("w.folder"), FontSize = 13, FontWeight = FontWeights.SemiBold, Margin = new Thickness(0, 0, 0, 6) });
            var row = new Grid();
            row.ColumnDefinitions.Add(new ColumnDefinition()); row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var path = new TextBox { Text = _opt.Dir, IsReadOnly = true, Style = (Style)Resources["Field"] };
            row.Children.Add(path);
            var change = Btn(Text.T("w.change"), false, () =>
            {
                using (var d = new System.Windows.Forms.FolderBrowserDialog { SelectedPath = Directory.Exists(_opt.Dir) ? _opt.Dir : IOPath.GetDirectoryName(_opt.Dir), ShowNewFolderButton = true })
                {
                    if (d.ShowDialog() != System.Windows.Forms.DialogResult.OK) return;
                    string chosen = d.SelectedPath;
                    // in una cartella non vuota si crea la sottocartella "Vault Safe"
                    if (!Installer.CanInstallIn(chosen))
                        chosen = IOPath.Combine(chosen, Installer.AppName);
                    _opt.Dir = chosen; path.Text = chosen;
                }
            });
            change.IsEnabled = !upgrade;
            Grid.SetColumn(change, 1); row.Children.Add(change);
            sp.Children.Add(row);
            long size = 0; try { size = Installer.PayloadSize(); } catch { }
            sp.Children.Add(P(Text.T("w.space", size > 0 ? Installer.FormatBytes(size) : "~300 MB"), 12.5, null, new Thickness(0, 8, 0, 20)));

            sp.Children.Add(Check(Text.T("w.desktop"), _opt.Desktop, v => _opt.Desktop = v));
            sp.Children.Add(Check(Text.T("w.assoc"), _opt.Associate, v => _opt.Associate = v));
            sp.Children.Add(P(Text.T("w.license"), 12, null, new Thickness(0, 6, 0, 0)));

            Page(sp, Btn(Text.T("b.cancel"), false, Close), Btn(upgrade ? Text.T("b.update") : Text.T("b.install"), true, () => _ = RunInstall()));
        }

        // 2. installazione
        async Task RunInstall()
        {
            if (Installer.RunningApp(_opt.Dir).Length > 0)
            {
                _redraw = () => _ = RunInstall();
                Steps(0);
                var warn = new StackPanel();
                warn.Children.Add(H(Text.T("w.title.up")));
                warn.Children.Add(Notice(Text.T("running"), false));
                Page(warn, Btn(Text.T("b.cancel"), false, ShowWelcome), Btn(Text.T("b.closeapp"), true, () => { Installer.CloseApp(_opt.Dir); _ = RunInstall(); }));
                return;
            }
            Steps(1);
            var sp = new StackPanel();
            sp.Children.Add(H(Text.T("p.title")));
            var status = P(Text.T("step.copy"), 14, null, new Thickness(0, 4, 0, 18));
            sp.Children.Add(status);
            var (bar, set) = ProgressBar();
            sp.Children.Add(bar);
            var pct = P("0%", 12.5, null, new Thickness(0, 8, 0, 0));
            sp.Children.Add(pct);
            var keys = new List<string> { "step.copy", "step.finish", "step.shortcuts", "step.register" };
            var (list, mark) = StepList(keys.ToArray());
            sp.Children.Add(list);
            Page(sp);
            _redraw = null; Busy(true);
            try
            {
                var opt = _opt;
                await Task.Run(() => Installer.Install(opt, (p, s) => Dispatcher.BeginInvoke(new Action(() => { set(p); status.Text = s; pct.Text = $"{Math.Round(p * 100)}%"; mark(s); }))));
                await Task.Delay(250);
                Busy(false);
                ShowDone();
            }
            catch (Exception ex)
            {
                Busy(false);
                void ShowError()
                {
                    Steps(1);
                    var err = new StackPanel();
                    err.Children.Add(H(Text.T("err.title")));
                    err.Children.Add(Notice(ex.Message, true));
                    Page(err, Btn(Text.T("b.close"), false, Close), Btn(Text.T("b.retry"), true, ShowWelcome));
                }
                _redraw = ShowError;
                ShowError();
            }
        }

        // 3. fatto
        void ShowDone()
        {
            _redraw = ShowDone;
            Steps(3);
            var sp = new StackPanel();
            sp.Children.Add(Badge(true));
            sp.Children.Add(H(Text.T("d.title")));
            sp.Children.Add(P(Text.T("d.lead"), 14, null, new Thickness(0, 0, 0, 24)));
            bool launch = true;
            sp.Children.Add(Check(Text.T("d.launch"), true, v => launch = v));
            Page(sp, Btn(Text.T("b.finish"), true, () => { if (launch) Installer.Launch(_opt.Dir); Close(); }));
        }

        // ------------------------------------------------------------------ disinstallazione
        void ShowUninstall()
        {
            _redraw = ShowUninstall;
            Steps(0);
            string dir = _existing?.Dir ?? IOPath.GetDirectoryName(Installer.SelfPath);
            var sp = new StackPanel();
            sp.Children.Add(H(Text.T("u.title")));
            if (_existing == null && !File.Exists(IOPath.Combine(dir, Installer.ExeName)))
            {
                sp.Children.Add(P(Text.T("u.none")));
                Page(sp, Btn(Text.T("b.close"), true, Close));
                return;
            }
            sp.Children.Add(P(Text.T("u.lead"), 14, null, new Thickness(0, 0, 0, 22)));
            sp.Children.Add(Notice(Text.T("u.keep"), false));
            Page(sp, Btn(Text.T("b.cancel"), false, Close), Btn(Text.T("u.go"), true, async () =>
            {
                Steps(1);
                var pg = new StackPanel();
                pg.Children.Add(H(Text.T("u.progress")));
                var status = P("", 14, null, new Thickness(0, 4, 0, 18)); pg.Children.Add(status);
                var (bar, set) = ProgressBar(); pg.Children.Add(bar);
                var (list, mark) = StepList("un.step.close", "un.step.files", "un.step.links"); pg.Children.Add(list);
                Page(pg);
                _redraw = null; Busy(true);
                try { await Task.Run(() => Installer.Uninstall(dir, (p, s) => Dispatcher.BeginInvoke(new Action(() => { set(p); status.Text = s; mark(s); })))); }
                catch { }
                await Task.Delay(250);
                Busy(false);
                void ShowRemoved()
                {
                    Steps(3);
                    var done = new StackPanel();
                    done.Children.Add(Badge(true));
                    done.Children.Add(H(Text.T("u.done")));
                    done.Children.Add(P(Text.T("u.done.lead")));
                    Page(done, Btn(Text.T("b.close"), true, () => { Installer.ScheduleSelfDelete(dir); Close(); }));
                }
                _redraw = ShowRemoved;
                ShowRemoved();
            }));
        }

        void Busy(bool on) { _busy = on; if (_langBar != null) _langBar.IsEnabled = !on; }

        public void Preview(string page)
        {
            if (page == "done") { ShowDone(); return; }
            if (page == "progress")
            {
                Steps(1);
                var sp = new StackPanel();
                sp.Children.Add(H(Text.T("p.title")));
                sp.Children.Add(P(Text.T("step.copy"), 14, null, new Thickness(0, 4, 0, 18)));
                var (bar, set) = ProgressBar(); sp.Children.Add(bar);
                sp.Children.Add(P("64%", 12.5, null, new Thickness(0, 8, 0, 0)));
                var (list, _) = StepList("step.copy", "step.finish", "step.shortcuts", "step.register");
                sp.Children.Add(list);
                Page(sp);
                _redraw = null;
                ContentRendered += (_, _) => set(0.64);
            }
        }

        // ------------------------------------------------------------------ pezzi
        static UIElement Badge(bool ok)
        {
            var g = new Grid { Width = 52, Height = 52, HorizontalAlignment = HorizontalAlignment.Left, Margin = new Thickness(0, 0, 0, 18) };
            g.Children.Add(new Border { CornerRadius = new CornerRadius(14), Background = ok ? OkSoft : BadSoft });
            g.Children.Add(new Path { Data = Geometry.Parse("M15 27l7 7 15-15"), Stroke = ok ? Ok : Bad, StrokeThickness = 3.2, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, StrokeLineJoin = PenLineJoin.Round });
            return g;
        }

        static UIElement Notice(string msg, bool error)
        {
            return new Border
            {
                CornerRadius = new CornerRadius(10), BorderThickness = new Thickness(1), Padding = new Thickness(14, 12, 14, 12), Margin = new Thickness(0, 6, 0, 0),
                Background = error ? BadSoft : AccentSoft, BorderBrush = error ? Bad : Accent,
                Child = new TextBlock { Text = msg, TextWrapping = TextWrapping.Wrap, Foreground = Text1, FontSize = 13.5 },
            };
        }

        /// <summary>Elenco dei passaggi sotto la barra: fatto (spunta verde), in corso (punto blu), da fare (cerchio grigio).</summary>
        static (UIElement, Action<string>) StepList(params string[] keys)
        {
            var sp = new StackPanel { Margin = new Thickness(0, 26, 0, 0) };
            var rows = new List<(string text, Grid icon, TextBlock label)>();
            foreach (var k in keys)
            {
                var row = new StackPanel { Orientation = Orientation.Horizontal, Margin = new Thickness(0, 0, 0, 12) };
                var icon = new Grid { Width = 20, Height = 20, Margin = new Thickness(0, 0, 12, 0), VerticalAlignment = VerticalAlignment.Center };
                var label = new TextBlock { Text = Text.T(k), FontSize = 13.5, Foreground = Muted, VerticalAlignment = VerticalAlignment.Center };
                row.Children.Add(icon); row.Children.Add(label); sp.Children.Add(row);
                rows.Add((Text.T(k), icon, label));
            }
            void Mark(int active)
            {
                for (int i = 0; i < rows.Count; i++)
                {
                    var icon = rows[i].icon; var label = rows[i].label;
                    icon.Children.Clear();
                    bool done = i < active, on = i == active;
                    icon.Children.Add(new Border { CornerRadius = new CornerRadius(10), Background = done ? OkSoft : on ? AccentSoft : Brushes.Transparent, BorderBrush = done || on ? null : LineStrong, BorderThickness = new Thickness(done || on ? 0 : 1.5) });
                    if (done) icon.Children.Add(new Path { Data = Geometry.Parse("M6 10.5l2.6 2.6L14 7.6"), Stroke = Ok, StrokeThickness = 2, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round, StrokeLineJoin = PenLineJoin.Round });
                    if (on) icon.Children.Add(new Ellipse { Width = 8, Height = 8, Fill = Accent });
                    label.Foreground = done || on ? Text1 : Muted;
                    label.FontWeight = on ? FontWeights.SemiBold : FontWeights.Normal;
                }
            }
            Mark(0);
            // il testo di stato dice a che punto siamo; "Fatto" (o un testo sconosciuto alla fine) chiude tutto
            void Update(string status)
            {
                int i = rows.FindIndex(r => r.text == status);
                if (i >= 0) Mark(i); else if (status == Text.T("step.done") || status == Text.T("un.step.done")) Mark(rows.Count);
            }
            return (sp, Update);
        }

        static (UIElement, Action<double>) ProgressBar()
        {
            var track = new Grid { Height = 8 };
            track.Children.Add(new Border { CornerRadius = new CornerRadius(4), Background = Line });
            var fill = new Border { CornerRadius = new CornerRadius(4), Background = Accent, HorizontalAlignment = HorizontalAlignment.Left, Width = 0 };
            track.Children.Add(fill);
            double last = 0;
            void Set(double p)
            {
                p = Math.Max(0, Math.Min(1, p));
                if (p < last) return; last = p;
                double w = track.ActualWidth * p;
                fill.BeginAnimation(WidthProperty, new DoubleAnimation(w, new Duration(TimeSpan.FromMilliseconds(180))));
            }
            return (track, Set);
        }

        const string StylesXaml = @"
<ResourceDictionary xmlns='http://schemas.microsoft.com/winfx/2006/xaml/presentation' xmlns:x='http://schemas.microsoft.com/winfx/2006/xaml'>
  <Style x:Key='Focus'>
    <Setter Property='Control.Template'><Setter.Value><ControlTemplate>
      <Border Margin='-3' CornerRadius='10' BorderThickness='2' BorderBrush='#5B5BF0'/>
    </ControlTemplate></Setter.Value></Setter>
  </Style>
  <Style x:Key='Secondary' TargetType='Button'>
    <Setter Property='FocusVisualStyle' Value='{StaticResource Focus}'/>
    <Setter Property='Foreground' Value='#0B1220'/><Setter Property='Background' Value='#FFFFFF'/><Setter Property='BorderBrush' Value='#CFD5DF'/>
    <Setter Property='FontWeight' Value='SemiBold'/><Setter Property='FontSize' Value='14'/><Setter Property='Height' Value='40'/><Setter Property='Padding' Value='18,0'/><Setter Property='Cursor' Value='Hand'/>
    <Setter Property='Template'><Setter.Value><ControlTemplate TargetType='Button'>
      <Border x:Name='B' Background='{TemplateBinding Background}' BorderBrush='{TemplateBinding BorderBrush}' BorderThickness='1' CornerRadius='8'>
        <ContentPresenter Margin='{TemplateBinding Padding}' HorizontalAlignment='Center' VerticalAlignment='Center'/>
      </Border>
      <ControlTemplate.Triggers>
        <Trigger Property='IsMouseOver' Value='True'><Setter TargetName='B' Property='Background' Value='#EEF1F5'/></Trigger>
        <Trigger Property='IsEnabled' Value='False'><Setter Property='Opacity' Value='0.5'/></Trigger>
      </ControlTemplate.Triggers>
    </ControlTemplate></Setter.Value></Setter>
  </Style>
  <Style x:Key='Primary' TargetType='Button' BasedOn='{StaticResource Secondary}'>
    <Setter Property='Foreground' Value='#FFFFFF'/><Setter Property='Background' Value='#5B5BF0'/><Setter Property='BorderBrush' Value='#5B5BF0'/>
    <Setter Property='Template'><Setter.Value><ControlTemplate TargetType='Button'>
      <Border x:Name='B' Background='{TemplateBinding Background}' BorderThickness='0' CornerRadius='8'>
        <ContentPresenter Margin='{TemplateBinding Padding}' HorizontalAlignment='Center' VerticalAlignment='Center'/>
      </Border>
      <ControlTemplate.Triggers>
        <Trigger Property='IsMouseOver' Value='True'><Setter TargetName='B' Property='Background' Value='#4646D8'/></Trigger>
        <Trigger Property='IsEnabled' Value='False'><Setter Property='Opacity' Value='0.5'/></Trigger>
      </ControlTemplate.Triggers>
    </ControlTemplate></Setter.Value></Setter>
  </Style>
  <Style x:Key='Close' TargetType='Button'>
    <Setter Property='Foreground' Value='#566074'/><Setter Property='Background' Value='Transparent'/><Setter Property='Cursor' Value='Hand'/>
    <Setter Property='FocusVisualStyle' Value='{x:Null}'/><Setter Property='IsTabStop' Value='False'/>
    <Setter Property='Template'><Setter.Value><ControlTemplate TargetType='Button'>
      <Border x:Name='B' Background='{TemplateBinding Background}'><ContentPresenter HorizontalAlignment='Center' VerticalAlignment='Center'/></Border>
      <ControlTemplate.Triggers>
        <Trigger Property='IsMouseOver' Value='True'><Setter TargetName='B' Property='Background' Value='#C42B1C'/><Setter Property='Foreground' Value='#FFFFFF'/></Trigger>
      </ControlTemplate.Triggers>
    </ControlTemplate></Setter.Value></Setter>
  </Style>
  <Style x:Key='Seg' TargetType='RadioButton'>
    <Setter Property='FocusVisualStyle' Value='{StaticResource Focus}'/><Setter Property='Cursor' Value='Hand'/>
    <Setter Property='Foreground' Value='#566074'/><Setter Property='FontSize' Value='12'/><Setter Property='FontWeight' Value='SemiBold'/>
    <Setter Property='Template'><Setter.Value><ControlTemplate TargetType='RadioButton'>
      <Border x:Name='B' CornerRadius='6' Background='Transparent' Padding='10,4'><ContentPresenter HorizontalAlignment='Center' VerticalAlignment='Center'/></Border>
      <ControlTemplate.Triggers>
        <Trigger Property='IsMouseOver' Value='True'><Setter Property='Foreground' Value='#0B1220'/></Trigger>
        <Trigger Property='IsChecked' Value='True'><Setter TargetName='B' Property='Background' Value='#FFFFFF'/><Setter Property='Foreground' Value='#5B5BF0'/></Trigger>
        <Trigger Property='IsEnabled' Value='False'><Setter Property='Opacity' Value='0.5'/></Trigger>
      </ControlTemplate.Triggers>
    </ControlTemplate></Setter.Value></Setter>
  </Style>
  <Style x:Key='Field' TargetType='TextBox'>
    <Setter Property='Height' Value='40'/><Setter Property='Padding' Value='10,0'/><Setter Property='VerticalContentAlignment' Value='Center'/>
    <Setter Property='Foreground' Value='#0B1220'/><Setter Property='Background' Value='#F6F7F9'/><Setter Property='BorderBrush' Value='#E2E6EC'/><Setter Property='FontSize' Value='13'/>
    <Setter Property='Template'><Setter.Value><ControlTemplate TargetType='TextBox'>
      <Border Background='{TemplateBinding Background}' BorderBrush='{TemplateBinding BorderBrush}' BorderThickness='1' CornerRadius='8'>
        <ScrollViewer x:Name='PART_ContentHost' Margin='{TemplateBinding Padding}' VerticalAlignment='Center' HorizontalScrollBarVisibility='Hidden' VerticalScrollBarVisibility='Disabled'/>
      </Border>
    </ControlTemplate></Setter.Value></Setter>
  </Style>
  <Style x:Key='Check' TargetType='CheckBox'>
    <Setter Property='FocusVisualStyle' Value='{StaticResource Focus}'/><Setter Property='Cursor' Value='Hand'/><Setter Property='Foreground' Value='#0B1220'/><Setter Property='FontSize' Value='14'/>
    <Setter Property='Template'><Setter.Value><ControlTemplate TargetType='CheckBox'>
      <Grid Background='Transparent'>
        <Grid.ColumnDefinitions><ColumnDefinition Width='Auto'/><ColumnDefinition/></Grid.ColumnDefinitions>
        <Border x:Name='Box' Width='20' Height='20' CornerRadius='5' BorderThickness='1.5' BorderBrush='#CFD5DF' Background='#FFFFFF' VerticalAlignment='Top' Margin='0,1,12,0'>
          <Path x:Name='Tick' Data='M4.5 10.2l3.4 3.3L15.5 6' Stroke='#FFFFFF' StrokeThickness='2.2' StrokeStartLineCap='Round' StrokeEndLineCap='Round' StrokeLineJoin='Round' Opacity='0' Margin='-1,-1,0,0'/>
        </Border>
        <ContentPresenter Grid.Column='1' VerticalAlignment='Center'/>
      </Grid>
      <ControlTemplate.Triggers>
        <Trigger Property='IsMouseOver' Value='True'><Setter TargetName='Box' Property='BorderBrush' Value='#5B5BF0'/></Trigger>
        <Trigger Property='IsChecked' Value='True'><Setter TargetName='Box' Property='Background' Value='#5B5BF0'/><Setter TargetName='Box' Property='BorderBrush' Value='#5B5BF0'/><Setter TargetName='Tick' Property='Opacity' Value='1'/></Trigger>
      </ControlTemplate.Triggers>
    </ControlTemplate></Setter.Value></Setter>
  </Style>
</ResourceDictionary>";
    }
}
