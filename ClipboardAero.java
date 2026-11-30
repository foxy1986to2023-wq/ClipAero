import java.awt.BorderLayout;
import java.awt.AWTException;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.Toolkit;
import java.awt.TrayIcon;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.border.EmptyBorder;

public final class ClipboardAero {
    private static final int POLL_INTERVAL_MS = 800;
    private static final int PREVIEW_LIMIT = 6000;

    private final JFrame frame = new JFrame("ClipAero");
    private final DefaultListModel<ClipItem> items = new DefaultListModel<ClipItem>();
    private final JList<ClipItem> historyList = new JList<ClipItem>(items);
    private final JTextArea textPreview = new JTextArea();
    private final JLabel imagePreview = new JLabel("", SwingConstants.CENTER);
    private final JPanel previewCards = new JPanel(new CardLayout());
    private final JLabel previewTitle = new JLabel("Предпросмотр");
    private final JLabel statusLabel = new JLabel("Запуск...");
    private final Set<String> storedFingerprints = new HashSet<String>();
    private final Set<String> suppressedFingerprints = new HashSet<String>();
    private final StorageSession storage;
    private final Timer pollTimer;
    private TrayIcon trayIcon;
    private volatile Process hotkeyProcess;
    private volatile boolean closing;
    private String lastClipboardSnapshot;

    private ClipboardAero() throws IOException {
        storage = new StorageSession();
        Runtime.getRuntime().addShutdownHook(new Thread(new Runnable() {
            public void run() {
                if (hotkeyProcess != null) {
                    hotkeyProcess.destroy();
                }
                try {
                    deleteTree(storage.sessionDirectory);
                } catch (IOException ex) {
                    System.err.println("Не удалось удалить временную историю: " + ex.getMessage());
                }
            }
        }, "ClipAero-cleanup"));

        buildWindow();
        installTrayIcon();
        startHotkeyListener();
        pollTimer = new Timer(POLL_INTERVAL_MS, event -> pollClipboard());
        pollTimer.start();
    }

    private void buildWindow() {
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.setMinimumSize(new Dimension(780, 520));
        frame.setSize(980, 650);
        frame.setLocationRelativeTo(null);

        AeroBackground background = new AeroBackground();
        background.setLayout(new BorderLayout(0, 16));
        background.setBorder(new EmptyBorder(22, 24, 16, 24));
        frame.setContentPane(background);

        JPanel header = new JPanel(new BorderLayout(12, 0));
        header.setOpaque(false);
        JLabel heading = new JLabel("ClipAero");
        heading.setFont(new Font("Segoe UI", Font.BOLD, 30));
        heading.setForeground(new Color(19, 70, 87));
        JLabel subtitle = new JLabel("История текста и изображений из буфера обмена");
        subtitle.setFont(new Font("Segoe UI", Font.PLAIN, 13));
        subtitle.setForeground(new Color(47, 105, 117));

        JPanel titles = new JPanel(new BorderLayout(0, 2));
        titles.setOpaque(false);
        titles.add(heading, BorderLayout.CENTER);
        titles.add(subtitle, BorderLayout.SOUTH);

        JLabel activeBadge = new JLabel("  ●  МОНИТОРИНГ ВКЛЮЧЁН  ");
        activeBadge.setFont(new Font("Segoe UI", Font.BOLD, 11));
        activeBadge.setForeground(new Color(24, 102, 91));
        activeBadge.setOpaque(true);
        activeBadge.setBackground(new Color(218, 249, 235));
        activeBadge.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(139, 218, 188)),
                new EmptyBorder(8, 8, 8, 8)));
        header.add(titles, BorderLayout.CENTER);
        header.add(activeBadge, BorderLayout.EAST);
        background.add(header, BorderLayout.NORTH);

        JPanel columns = new JPanel(new BorderLayout(16, 0));
        columns.setOpaque(false);
        columns.add(createHistoryPanel(), BorderLayout.WEST);
        columns.add(createPreviewPanel(), BorderLayout.CENTER);
        background.add(columns, BorderLayout.CENTER);

        statusLabel.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        statusLabel.setForeground(new Color(32, 87, 100));
        statusLabel.setText("Работает, пока запущено приложение. Тексты и фото сохраняются во временные файлы.");
        background.add(statusLabel, BorderLayout.SOUTH);

        historyList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        historyList.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        historyList.setFixedCellHeight(48);
        historyList.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(
                    JList<?> list, Object value, int index, boolean selected, boolean focus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(
                        list, value, index, selected, focus);
                label.setBorder(new EmptyBorder(4, 10, 4, 8));
                label.setForeground(selected ? Color.WHITE : new Color(34, 74, 83));
                if (!selected) {
                    label.setBackground(index % 2 == 0
                            ? new Color(247, 253, 252) : new Color(233, 247, 246));
                }
                return label;
            }
        });
        historyList.addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                showSelectedItem();
            }
        });
        historyList.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), "deleteItem");
        historyList.getActionMap().put("deleteItem", new javax.swing.AbstractAction() {
            public void actionPerformed(java.awt.event.ActionEvent event) {
                deleteSelectedItem();
            }
        });

        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                if (trayIcon == null) {
                    closeWindow();
                } else {
                    frame.setVisible(false);
                    statusLabel.setText("ClipAero работает в области уведомлений. Нажмите Win+V, чтобы открыть окно.");
                }
            }
        });
        frame.setVisible(true);
    }

    private void installTrayIcon() {
        if (!SystemTray.isSupported()) {
            statusLabel.setText("Win+V работает, пока окно открыто; системная область уведомлений недоступна.");
            return;
        }
        PopupMenu menu = new PopupMenu();
        MenuItem openItem = new MenuItem("Показать ClipAero");
        openItem.addActionListener(event -> showWindow());
        MenuItem exitItem = new MenuItem("Выход");
        exitItem.addActionListener(event -> closeWindow());
        menu.add(openItem);
        menu.addSeparator();
        menu.add(exitItem);

        trayIcon = new TrayIcon(createTrayImage(), "ClipAero", menu);
        trayIcon.setImageAutoSize(true);
        trayIcon.addActionListener(event -> showWindow());
        try {
            SystemTray.getSystemTray().add(trayIcon);
        } catch (AWTException ex) {
            trayIcon = null;
            statusLabel.setText("Не удалось добавить значок в область уведомлений: " + ex.getMessage());
        }
    }

    private Image createTrayImage() {
        BufferedImage icon = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = icon.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setColor(new Color(24, 126, 145));
        graphics.fillRoundRect(1, 1, 30, 30, 8, 8);
        graphics.setColor(Color.WHITE);
        graphics.setFont(new Font("Segoe UI", Font.BOLD, 19));
        graphics.drawString("C", 8, 23);
        graphics.dispose();
        return icon;
    }

    private void showWindow() {
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                frame.setVisible(true);
                frame.setExtendedState(JFrame.NORMAL);
                frame.toFront();
                frame.requestFocus();
            }
        });
    }

    private void startHotkeyListener() {
        Path script = Paths.get("clipaero-hotkey.ps1").toAbsolutePath();
        Path log = Paths.get("clipaero-hotkey.log").toAbsolutePath();
        if (!Files.isRegularFile(script)) {
            statusLabel.setText("Не найден clipaero-hotkey.ps1; сочетание Win+V недоступно.");
            return;
        }
        try {
            ProcessBuilder builder = new ProcessBuilder(
                    "powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden",
                    "-ExecutionPolicy", "Bypass", "-File", script.toString());
            builder.redirectErrorStream(true);
            builder.redirectOutput(log.toFile());
            hotkeyProcess = builder.start();
            final Process listener = hotkeyProcess;
            statusLabel.setText("Нажмите Win+V, чтобы открыть историю. Программа работает в фоне.");
            Thread monitor = new Thread(new Runnable() {
                public void run() {
                    try {
                        listener.waitFor();
                        if (!closing) {
                            SwingUtilities.invokeLater(new Runnable() {
                                public void run() {
                                    statusLabel.setText("Перехват Win+V остановился. Подробности: " + log);
                                }
                            });
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                }
            }, "ClipAero-hotkey-monitor");
            monitor.setDaemon(true);
            monitor.start();
        } catch (IOException ex) {
            statusLabel.setText("Не удалось включить Win+V: " + ex.getMessage());
        }
    }

    private JPanel createHistoryPanel() {
        GlassPanel panel = new GlassPanel();
        panel.setLayout(new BorderLayout(0, 10));
        panel.setBorder(new EmptyBorder(16, 16, 14, 14));
        panel.setPreferredSize(new Dimension(345, 100));

        JLabel title = new JLabel("История");
        title.setFont(new Font("Segoe UI", Font.BOLD, 19));
        title.setForeground(new Color(25, 78, 91));
        JLabel hint = new JLabel("Новые элементы сверху");
        hint.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        hint.setForeground(new Color(75, 120, 128));
        JPanel labels = new JPanel(new BorderLayout(0, 3));
        labels.setOpaque(false);
        labels.add(title, BorderLayout.CENTER);
        labels.add(hint, BorderLayout.SOUTH);

        JScrollPane scroll = new JScrollPane(historyList);
        scroll.setBorder(BorderFactory.createLineBorder(new Color(165, 211, 210)));
        scroll.getViewport().setBackground(new Color(245, 252, 251));
        scroll.setOpaque(false);

        JButton clearButton = new AeroButton("Очистить всё", false);
        clearButton.addActionListener(event -> clearHistory());
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setOpaque(false);
        bottom.add(clearButton, BorderLayout.EAST);

        panel.add(labels, BorderLayout.NORTH);
        panel.add(scroll, BorderLayout.CENTER);
        panel.add(bottom, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel createPreviewPanel() {
        GlassPanel panel = new GlassPanel();
        panel.setLayout(new BorderLayout(0, 12));
        panel.setBorder(new EmptyBorder(16, 18, 14, 18));

        previewTitle.setFont(new Font("Segoe UI", Font.BOLD, 19));
        previewTitle.setForeground(new Color(25, 78, 91));

        textPreview.setEditable(false);
        textPreview.setLineWrap(true);
        textPreview.setWrapStyleWord(true);
        textPreview.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        textPreview.setForeground(new Color(37, 75, 82));
        textPreview.setBackground(new Color(247, 253, 252));
        textPreview.setBorder(new EmptyBorder(14, 14, 14, 14));
        JScrollPane textScroll = new JScrollPane(textPreview);
        textScroll.setBorder(BorderFactory.createLineBorder(new Color(165, 211, 210)));

        imagePreview.setOpaque(true);
        imagePreview.setBackground(new Color(247, 253, 252));
        imagePreview.setBorder(BorderFactory.createLineBorder(new Color(165, 211, 210)));
        previewCards.setOpaque(false);
        previewCards.add(textScroll, "text");
        previewCards.add(imagePreview, "image");
        previewCards.add(emptyPreview(), "empty");

        JButton copyButton = new AeroButton("Скопировать", true);
        copyButton.addActionListener(event -> copySelectedItem());
        JButton deleteButton = new AeroButton("Удалить", false);
        deleteButton.addActionListener(event -> deleteSelectedItem());
        JPanel buttons = new JPanel(new BorderLayout(10, 0));
        buttons.setOpaque(false);
        buttons.add(deleteButton, BorderLayout.WEST);
        buttons.add(copyButton, BorderLayout.EAST);

        panel.add(previewTitle, BorderLayout.NORTH);
        panel.add(previewCards, BorderLayout.CENTER);
        panel.add(buttons, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel emptyPreview() {
        JPanel empty = new JPanel(new BorderLayout());
        empty.setOpaque(false);
        JLabel message = new JLabel("Скопируйте текст или изображение — оно появится здесь.",
                SwingConstants.CENTER);
        message.setFont(new Font("Segoe UI", Font.PLAIN, 14));
        message.setForeground(new Color(79, 125, 132));
        empty.add(message, BorderLayout.CENTER);
        return empty;
    }

    private void pollClipboard() {
        if (closing) {
            return;
        }
        try {
            Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
            Transferable contents = clipboard.getContents(null);
            if (contents == null) {
                return;
            }

            String text = null;
            if (contents.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                Object value = contents.getTransferData(DataFlavor.stringFlavor);
                if (value instanceof String) {
                    text = (String) value;
                }
            }

            Image image = null;
            if (contents.isDataFlavorSupported(DataFlavor.imageFlavor)) {
                Object value = contents.getTransferData(DataFlavor.imageFlavor);
                if (value instanceof Image) {
                    image = (Image) value;
                }
            }

            String textFingerprint = text == null ? null : fingerprintText(text);
            String imageFingerprint = image == null ? null : fingerprintImage(image);
            String snapshot = (textFingerprint == null ? "-" : "text:" + textFingerprint)
                    + "|" + (imageFingerprint == null ? "-" : "image:" + imageFingerprint);
            if (!snapshot.equals(lastClipboardSnapshot)) {
                lastClipboardSnapshot = snapshot;
                suppressedFingerprints.clear();
            }

            boolean changed = false;
            if (text != null) {
                String key = "text:" + textFingerprint;
                if (!storedFingerprints.contains(key) && !suppressedFingerprints.contains(key)) {
                    saveText(text, textFingerprint);
                    storedFingerprints.add(key);
                    changed = true;
                }
            }
            if (image != null) {
                String fingerprint = imageFingerprint;
                String key = "image:" + fingerprint;
                if (!storedFingerprints.contains(key) && !suppressedFingerprints.contains(key)) {
                    BufferedImage fullImage = toBufferedImage(image);
                    if (fullImage != null) {
                        Path file = storage.sessionDirectory.resolve(UUID.randomUUID().toString() + ".png");
                        if (!ImageIO.write(fullImage, "png", file.toFile())) {
                            throw new IOException("Не удалось сохранить изображение в PNG.");
                        }
                        storedFingerprints.add(key);
                        addItem(new ClipItem(ClipType.IMAGE, file, fingerprint, new Date()));
                        changed = true;
                    }
                }
            }
            if (changed) {
                statusLabel.setText("Добавлено в историю. " + items.getSize() + " элементов.");
            }
        } catch (IllegalStateException ex) {
            statusLabel.setText("Буфер обмена временно занят; повторная проверка через секунду.");
        } catch (UnsupportedFlavorException ex) {
            statusLabel.setText("Это содержимое буфера обмена не поддерживается.");
        } catch (IOException ex) {
            statusLabel.setText("Ошибка работы с временным файлом: " + ex.getMessage());
        }
    }

    private void saveText(String text, String fingerprint) throws IOException {
        Path file = storage.sessionDirectory.resolve(UUID.randomUUID().toString() + ".txt");
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
        addItem(new ClipItem(ClipType.TEXT, file, fingerprint, new Date()));
    }

    private void addItem(ClipItem item) {
        items.add(0, item);
        historyList.setSelectedIndex(0);
    }

    private void showSelectedItem() {
        ClipItem item = historyList.getSelectedValue();
        if (item == null) {
            previewTitle.setText("Предпросмотр");
            ((CardLayout) previewCards.getLayout()).show(previewCards, "empty");
            return;
        }
        previewTitle.setText(item.type.label + " · " + item.time);
        try {
            if (item.type == ClipType.TEXT) {
                textPreview.setText(readPreview(item.path, PREVIEW_LIMIT));
                textPreview.setCaretPosition(0);
                ((CardLayout) previewCards.getLayout()).show(previewCards, "text");
            } else {
                BufferedImage image = ImageIO.read(item.path.toFile());
                if (image == null) {
                    throw new IOException("Файл изображения повреждён.");
                }
                imagePreview.setIcon(new ImageIcon(scaleToFit(image, 520, 390)));
                ((CardLayout) previewCards.getLayout()).show(previewCards, "image");
            }
        } catch (IOException ex) {
            statusLabel.setText("Не удалось открыть элемент истории: " + ex.getMessage());
        }
    }

    private String readPreview(Path file, int limit) throws IOException {
        StringBuilder text = new StringBuilder();
        char[] buffer = new char[1024];
        try (java.io.Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            int count;
            while (text.length() <= limit && (count = reader.read(buffer, 0,
                    Math.min(buffer.length, limit + 1 - text.length()))) != -1) {
                text.append(buffer, 0, count);
            }
        }
        if (text.length() > limit) {
            text.setLength(limit);
            text.append("\n\n… предпросмотр сокращён");
        }
        return text.toString();
    }

    private void copySelectedItem() {
        ClipItem item = historyList.getSelectedValue();
        if (item == null) {
            return;
        }
        try {
            Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
            if (item.type == ClipType.TEXT) {
                String text = new String(Files.readAllBytes(item.path), StandardCharsets.UTF_8);
                clipboard.setContents(new StringSelection(text), null);
            } else {
                BufferedImage image = ImageIO.read(item.path.toFile());
                if (image == null) {
                    throw new IOException("Файл изображения повреждён.");
                }
                clipboard.setContents(new ImageTransferable(image), null);
            }
            statusLabel.setText("Элемент скопирован обратно в буфер обмена.");
        } catch (IOException ex) {
            statusLabel.setText("Не удалось прочитать элемент: " + ex.getMessage());
        } catch (IllegalStateException ex) {
            statusLabel.setText("Буфер обмена занят; попробуйте ещё раз.");
        }
    }

    private void deleteSelectedItem() {
        int index = historyList.getSelectedIndex();
        if (index < 0) {
            return;
        }
        ClipItem item = items.get(index);
        try {
            Files.deleteIfExists(item.path);
            String key = item.type.keyPrefix + item.fingerprint;
            storedFingerprints.remove(key);
            suppressedFingerprints.add(key);
            items.remove(index);
            if (items.getSize() > 0) {
                historyList.setSelectedIndex(Math.min(index, items.getSize() - 1));
            } else {
                showSelectedItem();
            }
            statusLabel.setText("Элемент удалён.");
        } catch (IOException ex) {
            statusLabel.setText("Не удалось удалить файл: " + ex.getMessage());
        }
    }

    private void clearHistory() {
        if (items.isEmpty()) {
            return;
        }
        int answer = JOptionPane.showConfirmDialog(frame,
                "Удалить все сохранённые тексты и изображения?",
                "Очистить историю", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (answer != JOptionPane.YES_OPTION) {
            return;
        }
        List<Path> failedFiles = new ArrayList<Path>();
        for (int i = items.size() - 1; i >= 0; i--) {
            ClipItem item = items.get(i);
            try {
                Files.deleteIfExists(item.path);
                String key = item.type.keyPrefix + item.fingerprint;
                storedFingerprints.remove(key);
                suppressedFingerprints.add(key);
                items.remove(i);
            } catch (IOException ex) {
                failedFiles.add(item.path);
            }
        }
        imagePreview.setIcon(null);
        textPreview.setText("");
        if (items.isEmpty()) {
            showSelectedItem();
        } else {
            historyList.setSelectedIndex(Math.min(historyList.getSelectedIndex(), items.size() - 1));
        }
        if (!failedFiles.isEmpty()) {
            statusLabel.setText("Не удалось удалить " + failedFiles.size() + " временных файлов.");
            return;
        }
        storedFingerprints.clear();
        statusLabel.setText("История очищена.");
    }

    private void closeWindow() {
        if (closing) {
            return;
        }
        closing = true;
        pollTimer.stop();
        try {
            deleteTree(storage.sessionDirectory);
        } catch (IOException ex) {
            closing = false;
            pollTimer.start();
            JOptionPane.showMessageDialog(frame,
                    "Не удалось очистить временные файлы: " + ex.getMessage(),
                    "Ошибка очистки", JOptionPane.ERROR_MESSAGE);
            return;
        }
        stopHotkeyListener();
        try {
            storage.close();
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(frame,
                    "Не удалось корректно освободить блокировку приложения: " + ex.getMessage(),
                    "Ошибка завершения", JOptionPane.ERROR_MESSAGE);
        }
        if (trayIcon != null) {
            SystemTray.getSystemTray().remove(trayIcon);
            trayIcon = null;
        }
        frame.dispose();
    }

    private void stopHotkeyListener() {
        if (hotkeyProcess == null) {
            return;
        }
        hotkeyProcess.destroy();
        try {
            if (!hotkeyProcess.waitFor(2, TimeUnit.SECONDS)) {
                hotkeyProcess.destroyForcibly();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            hotkeyProcess.destroyForcibly();
        }
        hotkeyProcess = null;
    }

    private String fingerprintText(String text) {
        return digest(text.getBytes(StandardCharsets.UTF_8));
    }

    private String fingerprintImage(Image image) {
        int width = image.getWidth(null);
        int height = image.getHeight(null);
        if (width <= 0 || height <= 0) {
            return "unavailable";
        }
        BufferedImage sample = new BufferedImage(48, 48, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = sample.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        graphics.drawImage(image, 0, 0, 48, 48, null);
        graphics.dispose();

        MessageDigest digest = newDigest();
        digest.update((width + "x" + height + ":").getBytes(StandardCharsets.UTF_8));
        for (int y = 0; y < sample.getHeight(); y++) {
            for (int x = 0; x < sample.getWidth(); x++) {
                int pixel = sample.getRGB(x, y);
                digest.update((byte) (pixel >>> 16));
                digest.update((byte) (pixel >>> 8));
                digest.update((byte) pixel);
            }
        }
        return toHex(digest.digest());
    }

    private String digest(byte[] bytes) {
        return toHex(newDigest().digest(bytes));
    }

    private MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("В Java отсутствует SHA-256.", ex);
        }
    }

    private String toHex(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            hex.append(String.format("%02x", value & 0xff));
        }
        return hex.toString();
    }

    private BufferedImage toBufferedImage(Image image) {
        int width = image.getWidth(null);
        int height = image.getHeight(null);
        if (width <= 0 || height <= 0) {
            return null;
        }
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = result.createGraphics();
        graphics.drawImage(image, 0, 0, null);
        graphics.dispose();
        return result;
    }

    private BufferedImage scaleToFit(BufferedImage source, int maxWidth, int maxHeight) {
        double scale = Math.min(1.0, Math.min(
                (double) maxWidth / source.getWidth(),
                (double) maxHeight / source.getHeight()));
        int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
        BufferedImage scaled = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = scaled.createGraphics();
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        graphics.drawImage(source, 0, 0, width, height, null);
        graphics.dispose();
        return scaled;
    }

    private static void deleteTree(Path path) throws IOException {
        if (path == null || !Files.exists(path)) {
            return;
        }
        Files.walkFileTree(path, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException error) throws IOException {
                if (error != null) {
                    throw error;
                }
                Files.deleteIfExists(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static final class StorageSession implements AutoCloseable {
        private final Path rootDirectory;
        private final Path sessionDirectory;
        private final FileChannel lockChannel;
        private final FileLock lock;

        private StorageSession() throws IOException {
            rootDirectory = Paths.get(System.getProperty("java.io.tmpdir"), "ClipAero");
            Files.createDirectories(rootDirectory);
            Path lockPath = rootDirectory.resolve("app.lock");
            lockChannel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            FileLock acquiredLock;
            try {
                acquiredLock = lockChannel.tryLock();
            } catch (OverlappingFileLockException ex) {
                lockChannel.close();
                throw new IOException("ClipAero уже запущен.", ex);
            }
            if (acquiredLock == null) {
                lockChannel.close();
                throw new IOException("ClipAero уже запущен.");
            }
            lock = acquiredLock;

            try (DirectoryStream<Path> children = Files.newDirectoryStream(rootDirectory, "session-*")) {
                for (Path child : children) {
                    deleteTree(child);
                }
            } catch (IOException ex) {
                close();
                throw ex;
            }

            sessionDirectory = rootDirectory.resolve("session-" + UUID.randomUUID().toString());
            try {
                Files.createDirectory(sessionDirectory);
            } catch (IOException ex) {
                close();
                throw ex;
            }
        }

        public void close() throws IOException {
            IOException failure = null;
            try {
                lock.release();
            } catch (IOException ex) {
                failure = ex;
            }
            try {
                lockChannel.close();
            } catch (IOException ex) {
                if (failure == null) {
                    failure = ex;
                }
            }
            if (failure != null) {
                throw failure;
            }
        }
    }

    private enum ClipType {
        TEXT("Текст", "text:"),
        IMAGE("Изображение", "image:");

        private final String label;
        private final String keyPrefix;

        ClipType(String label, String keyPrefix) {
            this.label = label;
            this.keyPrefix = keyPrefix;
        }
    }

    private static final class ClipItem {
        private final ClipType type;
        private final Path path;
        private final String fingerprint;
        private final String time;

        private ClipItem(ClipType type, Path path, String fingerprint, Date date) {
            this.type = type;
            this.path = path;
            this.fingerprint = fingerprint;
            this.time = new SimpleDateFormat("HH:mm:ss").format(date);
        }

        @Override
        public String toString() {
            return type.label + "   ·   " + time;
        }
    }

    private static final class ImageTransferable implements Transferable {
        private final Image image;

        private ImageTransferable(Image image) {
            this.image = image;
        }

        public DataFlavor[] getTransferDataFlavors() {
            return new DataFlavor[] { DataFlavor.imageFlavor };
        }

        public boolean isDataFlavorSupported(DataFlavor flavor) {
            return DataFlavor.imageFlavor.equals(flavor);
        }

        public Object getTransferData(DataFlavor flavor)
                throws UnsupportedFlavorException, IOException {
            if (!isDataFlavorSupported(flavor)) {
                throw new UnsupportedFlavorException(flavor);
            }
            return image;
        }
    }

    private static class GlassPanel extends JPanel {
        private GlassPanel() {
            setOpaque(false);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(new Color(247, 255, 254, 211));
            g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 20, 20);
            g.setColor(new Color(255, 255, 255, 190));
            g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 20, 20);
            g.dispose();
            super.paintComponent(graphics);
        }
    }

    private static final class AeroBackground extends JPanel {
        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setPaint(new java.awt.GradientPaint(0, 0, new Color(213, 248, 246),
                    0, getHeight(), new Color(122, 200, 202)));
            g.fillRect(0, 0, getWidth(), getHeight());
            g.setColor(new Color(255, 255, 255, 48));
            g.fillOval(getWidth() - 310, -180, 420, 420);
            g.setColor(new Color(233, 255, 251, 55));
            g.fillOval(getWidth() - 500, getHeight() - 240, 650, 310);
            g.setColor(new Color(255, 255, 255, 35));
            g.fillOval(-180, getHeight() - 210, 510, 270);
            g.dispose();
        }
    }

    private static final class AeroButton extends JButton {
        private final boolean primary;

        private AeroButton(String text, boolean primary) {
            super(text);
            this.primary = primary;
            setFont(new Font("Segoe UI", Font.BOLD, 13));
            setForeground(primary ? Color.WHITE : new Color(37, 91, 101));
            setBorder(new EmptyBorder(9, 15, 9, 15));
            setContentAreaFilled(false);
            setFocusPainted(false);
            setOpaque(false);
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Color top = primary ? new Color(44, 158, 162) : new Color(246, 255, 253);
            Color bottom = primary ? new Color(26, 119, 142) : new Color(216, 241, 238);
            if (getModel().isPressed()) {
                top = bottom;
            }
            g.setPaint(new java.awt.GradientPaint(0, 0, top, 0, getHeight(), bottom));
            g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 14, 14);
            g.setColor(primary ? new Color(255, 255, 255, 85) : new Color(255, 255, 255, 210));
            g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 14, 14);
            g.dispose();
            super.paintComponent(graphics);
        }
    }

    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ex) {
            System.err.println("Не удалось включить системный стиль Swing: " + ex.getMessage());
        }
        SwingUtilities.invokeLater(new Runnable() {
            public void run() {
                try {
                    new ClipboardAero();
                } catch (IOException ex) {
                    JOptionPane.showMessageDialog(null, ex.getMessage(),
                            "Не удалось запустить ClipAero", JOptionPane.ERROR_MESSAGE);
                }
            }
        });
    }
}
