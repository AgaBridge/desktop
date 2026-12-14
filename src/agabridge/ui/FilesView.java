package agabridge.ui;

import agabridge.service.IncomingFileReceiver;
import agabridge.service.SyncTransport;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.datatransfer.DataFlavor;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDragEvent;
import java.awt.dnd.DropTargetDropEvent;
import java.awt.dnd.DropTargetEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;

/**
 * Dosya Aktarimi sayfasi: kareli ve kesikli cizgili surukle-birak alani ile dosya gonderir.
 */
public class FilesView extends JPanel {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int MAX_RECORDS = 100;

    private final SyncTransport transport;
    private final Consumer<String> feedbackConsumer;
    private final ExecutorService transferExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "agabridge-file-sender");
        t.setDaemon(true);
        return t;
    });
    private final IncomingFileReceiver incomingReceiver;

    private final List<TransferRecord> records = new ArrayList<>();
    private File selectedFile;
    private boolean transferring = false;

    private DropZonePanel dropZone;
    private DropIconView dropIconView;
    private JLabel selectedFileLabel;
    private JLabel selectedSizeLabel;
    private StyledButton removeFileBtn;
    private StyledButton chooseBtn;
    private StyledButton sendBtn;
    private JProgressBar progressBar;
    private JPanel historyListPanel;

    private record TransferRecord(String fileName, String sizeText, String direction, String status, String time, File savedFile) {
    }

    public FilesView(SyncTransport transport, Consumer<String> feedbackConsumer) {
        this.transport = transport;
        this.feedbackConsumer = feedbackConsumer;
        this.incomingReceiver = new IncomingFileReceiver(createIncomingListener());

        setOpaque(false);
        setLayout(new BorderLayout(0, 14));
        setBorder(new EmptyBorder(20, 24, 18, 24));

        add(buildSenderCard(), BorderLayout.NORTH);
        add(buildHistorySection(), BorderLayout.CENTER);
    }

    private IncomingFileReceiver.Listener createIncomingListener() {
        return new IncomingFileReceiver.Listener() {
            @Override
            public void onTransferStarted(String fileName, long expectedBytes) {
                SwingUtilities.invokeLater(() -> {
                    if (!transferring) {
                        progressBar.setValue(0);
                        progressBar.setString("Alınıyor: " + fileName + " (%0)");
                        progressBar.setVisible(true);
                    }
                    feedbackConsumer.accept("Telefondan dosya alınıyor: " + fileName);
                });
            }

            @Override
            public void onTransferProgress(String fileName, long receivedBytes, long expectedBytes, int percent) {
                SwingUtilities.invokeLater(() -> {
                    if (!transferring) {
                        progressBar.setValue(percent);
                        progressBar.setString("Alınıyor: " + fileName + " (" + percent + "% • "
                                + formatSize(receivedBytes) + " / " + formatSize(expectedBytes) + ")");
                        progressBar.setVisible(true);
                    }
                });
            }

            @Override
            public void onTransferCompleted(String fileName, long finalBytes, Path savedPath, boolean success) {
                String time = LocalTime.now().format(TIME_FORMAT);
                SwingUtilities.invokeLater(() -> {
                    if (!transferring) {
                        progressBar.setVisible(false);
                    }
                    addHistoryRecord(new TransferRecord(
                            fileName,
                            formatSize(finalBytes),
                            "Alındı",
                            success ? "Tamamlandı" : "Başarısız",
                            time,
                            savedPath.toFile()
                    ));
                    refreshHistory();
                    feedbackConsumer.accept(success
                            ? fileName + " kaydedildi: " + savedPath
                            : fileName + " kaydedilirken hata oluştu.");
                });
            }

            @Override
            public void onTransferError(String message) {
                SwingUtilities.invokeLater(() -> {
                    if (!transferring) {
                        progressBar.setVisible(false);
                    }
                    feedbackConsumer.accept(message);
                });
            }

            @Override
            public void onTransfersCanceled() {
                SwingUtilities.invokeLater(() -> {
                    if (!transferring) {
                        progressBar.setVisible(false);
                    }
                });
            }
        };
    }

    private void addHistoryRecord(TransferRecord record) {
        records.add(0, record);
        while (records.size() > MAX_RECORDS) {
            records.remove(records.size() - 1);
        }
    }

    public void refreshOnZoom() {
        refreshHistory();
        revalidate();
        repaint();
    }

    private JPanel buildSenderCard() {
        RoundedPanel card = new RoundedPanel(20, Theme.BG_CARD, Theme.BORDER, new BorderLayout(0, 12));
        card.setBorder(new EmptyBorder(16, 18, 16, 18));

        JLabel title = new JLabel("Telefona Dosya Gönder");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);

        dropZone = new DropZonePanel();
        dropZone.setLayout(new BoxLayout(dropZone, BoxLayout.Y_AXIS));
        dropZone.setBorder(new EmptyBorder(20, 18, 18, 18));
        dropZone.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        dropZone.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (!transferring) {
                    openFileChooser();
                }
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                dropZone.setHovered(true);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                dropZone.setHovered(false);
            }
        });

        dropIconView = new DropIconView();
        dropIconView.setAlignmentX(Component.CENTER_ALIGNMENT);

        selectedFileLabel = new JLabel("Dosyayı buraya sürükleyin veya tıklayıp seçin", SwingConstants.CENTER);
        selectedFileLabel.putClientProperty("html.disable", Boolean.TRUE);
        selectedFileLabel.setFont(Theme.FONT_BODY_BOLD);
        selectedFileLabel.setForeground(Theme.TEXT_PRIMARY);
        selectedFileLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
        selectedFileLabel.setMinimumSize(new Dimension(0, 0));

        selectedSizeLabel = new JLabel("Fotoğraf, PDF, APK, ZIP veya herhangi bir dosya", SwingConstants.CENTER);
        selectedSizeLabel.putClientProperty("html.disable", Boolean.TRUE);
        selectedSizeLabel.setFont(Theme.FONT_SMALL);
        selectedSizeLabel.setForeground(Theme.TEXT_MUTED);
        selectedSizeLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
        selectedSizeLabel.setMinimumSize(new Dimension(0, 0));

        removeFileBtn = new StyledButton("Koyulan Dosyayı Kaldır", Theme.BG_CARD_ALT, Theme.DANGER, Theme.TEXT_PRIMARY, 10, Theme.FONT_SMALL, Theme.BORDER);
        removeFileBtn.setMargin(new Insets(4, 12, 4, 12));
        removeFileBtn.setMinHeight(28);
        removeFileBtn.setAlignmentX(Component.CENTER_ALIGNMENT);
        removeFileBtn.setVisible(false);
        removeFileBtn.addActionListener(e -> clearSelectedFile());

        dropZone.add(Box.createVerticalGlue());
        dropZone.add(dropIconView);
        dropZone.add(Box.createVerticalStrut(10));
        dropZone.add(selectedFileLabel);
        dropZone.add(Box.createVerticalStrut(4));
        dropZone.add(selectedSizeLabel);
        dropZone.add(Box.createVerticalStrut(10));
        dropZone.add(removeFileBtn);
        dropZone.add(Box.createVerticalGlue());

        if (!java.awt.GraphicsEnvironment.isHeadless()) {
            new DropTarget(dropZone, new DropTargetAdapter() {
                @Override
                public void dragEnter(DropTargetDragEvent dtde) {
                    dropZone.setDragActive(true);
                    dropIconView.setDragActive(true);
                }

                @Override
                public void dragExit(DropTargetEvent dte) {
                    dropZone.setDragActive(false);
                    dropIconView.setDragActive(false);
                }

                @Override
                public void drop(DropTargetDropEvent dtde) {
                    dropZone.setDragActive(false);
                    dropIconView.setDragActive(false);
                    try {
                        dtde.acceptDrop(DnDConstants.ACTION_COPY);
                        Object data = dtde.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                        if (data instanceof List<?> list && !list.isEmpty() && list.get(0) instanceof File f && f.isFile()) {
                            setSelectedFile(f);
                        }
                        dtde.dropComplete(true);
                    } catch (Exception ex) {
                        dtde.dropComplete(false);
                    }
                }
            });
        }

        progressBar = new JProgressBar(0, 100);
        progressBar.setStringPainted(true);
        progressBar.setValue(0);
        progressBar.setVisible(false);
        progressBar.setBackground(Theme.BG_INPUT);
        progressBar.setForeground(Theme.ACCENT);
        progressBar.setBorder(BorderFactory.createLineBorder(Theme.BORDER));

        JPanel actions = new JPanel(new WrapLayout(FlowLayout.RIGHT, 8, 4));
        actions.setOpaque(false);

        chooseBtn = new StyledButton("Dosya Seç", Theme.BG_CARD_ALT, Theme.BORDER, Theme.TEXT_PRIMARY, 10, Theme.FONT_SMALL, Theme.BORDER);
        chooseBtn.addActionListener(e -> openFileChooser());

        sendBtn = new StyledButton("Telefona Gönder", Theme.ACCENT, Theme.ACCENT_HOVER, Color.WHITE, 10, Theme.FONT_SMALL);
        sendBtn.setEnabled(false);
        sendBtn.addActionListener(e -> startSend());

        actions.add(chooseBtn);
        actions.add(sendBtn);

        JPanel southBox = new JPanel(new BorderLayout(0, 10));
        southBox.setOpaque(false);
        southBox.add(progressBar, BorderLayout.NORTH);
        southBox.add(actions, BorderLayout.SOUTH);

        card.add(title, BorderLayout.NORTH);
        card.add(dropZone, BorderLayout.CENTER);
        card.add(southBox, BorderLayout.SOUTH);
        return card;
    }

    private JPanel buildHistorySection() {
        JPanel section = new JPanel(new BorderLayout(0, 10));
        section.setOpaque(false);

        JPanel headRow = new JPanel(new BorderLayout(12, 0));
        headRow.setOpaque(false);

        JLabel title = new JLabel("Aktarım Geçmişi");
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);

        Path incomingDir = IncomingFileReceiver.resolveIncomingDir();
        JLabel savePathInfo = new JLabel("Klasör: " + incomingDir, SwingConstants.RIGHT);
        savePathInfo.putClientProperty("html.disable", Boolean.TRUE);
        savePathInfo.setFont(Theme.FONT_SMALL);
        savePathInfo.setForeground(Theme.TEXT_MUTED);
        savePathInfo.setMinimumSize(new Dimension(0, 0));
        savePathInfo.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        savePathInfo.setToolTipText("Gelen dosyalar klasörünü aç: " + incomingDir);
        savePathInfo.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                openIncomingDirectory();
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                savePathInfo.setForeground(Theme.ACCENT);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                savePathInfo.setForeground(Theme.TEXT_MUTED);
            }
        });

        headRow.add(title, BorderLayout.WEST);
        headRow.add(savePathInfo, BorderLayout.CENTER);

        historyListPanel = new JPanel();
        historyListPanel.setOpaque(false);
        historyListPanel.setLayout(new BoxLayout(historyListPanel, BoxLayout.Y_AXIS));
        historyListPanel.setBorder(new EmptyBorder(0, 0, 4, 4));

        ScrollablePanel historyWrap = new ScrollablePanel(new BorderLayout());
        historyWrap.setOpaque(true);
        historyWrap.setBackground(Theme.BG_WORKSPACE);
        historyWrap.add(historyListPanel, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(historyWrap);
        scroll.setOpaque(false);
        scroll.getViewport().setBackground(Theme.BG_WORKSPACE);
        ModernScrollBarUI.styleScrollPane(scroll, false);

        section.add(headRow, BorderLayout.NORTH);
        section.add(scroll, BorderLayout.CENTER);
        refreshHistory();
        return section;
    }

    private void openIncomingDirectory() {
        try {
            Path dir = IncomingFileReceiver.resolveIncomingDir();
            Files.createDirectories(dir);
            openReceivedTarget(dir.toFile(), false);
        } catch (Exception ex) {
            feedbackConsumer.accept("Klasör açılamadı: " + ex.getMessage());
        }
    }

    private void openFileChooser() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Gönderilecek Dosyayı Seçin");
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File chosen = chooser.getSelectedFile();
            if (chosen != null && chosen.isFile()) {
                setSelectedFile(chosen);
            }
        }
    }

    private void setSelectedFile(File file) {
        this.selectedFile = file;
        dropZone.setHasFile(true);
        dropIconView.setHasFile(true);
        selectedFileLabel.setText(file.getName());
        selectedFileLabel.setToolTipText(file.getName());
        String sub = formatSize(file.length()) + "  •  " + file.getAbsolutePath();
        selectedSizeLabel.setText(sub);
        selectedSizeLabel.setToolTipText(sub);
        removeFileBtn.setVisible(true);
        sendBtn.setEnabled(!transferring);
    }

    private void clearSelectedFile() {
        if (transferring) {
            return;
        }
        this.selectedFile = null;
        dropZone.setHasFile(false);
        dropIconView.setHasFile(false);
        selectedFileLabel.setText("Dosyayı buraya sürükleyin veya tıklayıp seçin");
        selectedFileLabel.setToolTipText(null);
        selectedSizeLabel.setText("Fotoğraf, PDF, APK, ZIP veya herhangi bir dosya");
        selectedSizeLabel.setToolTipText(null);
        removeFileBtn.setVisible(false);
        sendBtn.setEnabled(false);
        feedbackConsumer.accept("Seçili dosya kaldırıldı.");
    }

    private void startSend() {
        if (transferring || selectedFile == null) {
            return;
        }
        if (!transport.getState().connected()) {
            feedbackConsumer.accept("Dosya göndermek için önce telefona bağlanın.");
            return;
        }

        final File targetFile = selectedFile;
        transferring = true;
        chooseBtn.setEnabled(false);
        removeFileBtn.setEnabled(false);
        sendBtn.setEnabled(false);
        progressBar.setValue(0);
        progressBar.setString("Başlatılıyor...");
        progressBar.setVisible(true);

        transferExecutor.submit(() -> {
            boolean ok = transport.sendFile(targetFile, (sent, total) -> {
                int pct = total <= 0 ? 100 : (int) Math.min(100, (sent * 100L) / total);
                SwingUtilities.invokeLater(() -> {
                    progressBar.setValue(pct);
                    progressBar.setString(pct + "%  (" + formatSize(sent) + " / " + formatSize(total) + ")");
                });
            });

            SwingUtilities.invokeLater(() -> {
                transferring = false;
                chooseBtn.setEnabled(true);
                removeFileBtn.setEnabled(true);
                sendBtn.setEnabled(selectedFile != null);
                progressBar.setVisible(false);

                String time = LocalTime.now().format(TIME_FORMAT);
                addHistoryRecord(new TransferRecord(
                        targetFile.getName(),
                        formatSize(targetFile.length()),
                        "Gönderildi",
                        ok ? "Tamamlandı" : "Başarısız",
                        time,
                        targetFile
                ));
                refreshHistory();
            });
        });
    }

    private void refreshHistory() {
        historyListPanel.removeAll();
        if (records.isEmpty()) {
            JLabel empty = new JLabel("Henüz dosya aktarımı yapılmadı.");
            empty.setFont(Theme.FONT_BODY);
            empty.setForeground(Theme.TEXT_MUTED);
            empty.setBorder(new EmptyBorder(16, 4, 4, 4));
            historyListPanel.add(empty);
        } else {
            for (TransferRecord rec : records) {
                historyListPanel.add(buildRecordRow(rec));
                historyListPanel.add(Box.createVerticalStrut(6));
            }
        }
        historyListPanel.revalidate();
        historyListPanel.repaint();
    }

    private JPanel buildRecordRow(TransferRecord rec) {
        RoundedPanel row = new RoundedPanel(12, Theme.BG_CARD, Theme.BORDER, new BorderLayout(0, 6));
        row.setBorder(new EmptyBorder(8, 12, 8, 12));

        JPanel topLine = new JPanel(new BorderLayout(10, 0));
        topLine.setOpaque(false);

        boolean received = "Alındı".equals(rec.direction());
        RoundedPanel badge = new RoundedPanel(
                8,
                received ? Theme.PHONE_BADGE_BG : Theme.DESKTOP_BADGE_BG,
                null,
                new FlowLayout(FlowLayout.LEFT, 8, 3)
        );
        JLabel badgeText = new JLabel(rec.direction());
        badgeText.setFont(Theme.FONT_SMALL);
        badgeText.setForeground(received ? Theme.PHONE_BADGE_FG : Theme.DESKTOP_BADGE_FG);
        badge.add(badgeText);

        JPanel westWrap = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        westWrap.setOpaque(false);
        westWrap.add(badge);

        String fullName = rec.fileName() + "  (" + rec.sizeText() + ")";
        JLabel nameLabel = new JLabel(fullName);
        nameLabel.putClientProperty("html.disable", Boolean.TRUE);
        nameLabel.setFont(Theme.FONT_BODY);
        nameLabel.setForeground(Theme.TEXT_PRIMARY);
        nameLabel.setToolTipText(fullName);
        nameLabel.setMinimumSize(new Dimension(0, 0));

        JLabel metaLabel = new JLabel(rec.status() + " • " + rec.time());
        metaLabel.setFont(Theme.FONT_SMALL);
        metaLabel.setForeground("Tamamlandı".equals(rec.status()) ? Theme.SUCCESS : Theme.DANGER);

        topLine.add(westWrap, BorderLayout.WEST);
        topLine.add(nameLabel, BorderLayout.CENTER);
        topLine.add(metaLabel, BorderLayout.EAST);

        row.add(topLine, BorderLayout.CENTER);

        if (received && rec.savedFile() != null && rec.savedFile().exists()) {
            JPanel actionBar = new JPanel(new WrapLayout(FlowLayout.RIGHT, 6, 2));
            actionBar.setOpaque(false);
            int btnH = Math.max(24, Theme.scaled(24));
            Insets btnIns = new Insets(Theme.scaled(3), Theme.scaled(9), Theme.scaled(3), Theme.scaled(9));

            StyledButton openFileBtn = new StyledButton("Aç", Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.TEXT_PRIMARY, 8, Theme.FONT_SMALL, Theme.BORDER);
            openFileBtn.setMinHeight(btnH);
            openFileBtn.setMargin(btnIns);
            openFileBtn.addActionListener(e -> openReceivedTarget(rec.savedFile(), false));
            actionBar.add(openFileBtn);

            StyledButton saveAsBtn = new StyledButton("Kaydet", Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.SUCCESS, 8, Theme.FONT_SMALL, Theme.BORDER);
            saveAsBtn.setMinHeight(btnH);
            saveAsBtn.setMargin(btnIns);
            saveAsBtn.addActionListener(e -> saveReceivedCopy(rec.savedFile()));
            actionBar.add(saveAsBtn);

            StyledButton folderBtn = new StyledButton("Klasör", Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.ACCENT, 8, Theme.FONT_SMALL, Theme.BORDER);
            folderBtn.setMinHeight(btnH);
            folderBtn.setMargin(btnIns);
            folderBtn.addActionListener(e -> openReceivedTarget(rec.savedFile(), true));
            actionBar.add(folderBtn);

            row.add(actionBar, BorderLayout.SOUTH);
        }
        return row;
    }

    public void handleIncomingStart(String payload) {
        incomingReceiver.handleStart(payload);
    }

    public void handleIncomingChunk(String payload) {
        incomingReceiver.handleChunk(payload);
    }

    public void handleIncomingEnd(String payload) {
        incomingReceiver.handleEnd(payload);
    }

    public void cancelIncomingTransfers() {
        incomingReceiver.cancelAll();
    }

    private void openReceivedTarget(File file, boolean openFolderOnly) {
        if (file == null || !file.exists()) {
            feedbackConsumer.accept("Dosya bulunamadı.");
            return;
        }
        File folder = file.getParentFile() != null ? file.getParentFile() : file;
        File target = openFolderOnly ? folder : file;
        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        try {
            if (os.contains("linux")) {
                new ProcessBuilder("xdg-open", target.getAbsolutePath()).start();
                return;
            }
            if (os.contains("win")) {
                if (openFolderOnly) {
                    new ProcessBuilder("explorer.exe", "/select," + file.getAbsolutePath()).start();
                    return;
                }
                if (java.awt.Desktop.isDesktopSupported()) {
                    try {
                        java.awt.Desktop.getDesktop().open(file);
                        return;
                    } catch (Exception ignored) {
                    }
                }
                new ProcessBuilder("explorer.exe", file.getAbsolutePath()).start();
                return;
            }
            if (java.awt.Desktop.isDesktopSupported()) {
                java.awt.Desktop.getDesktop().open(target);
                return;
            }
            feedbackConsumer.accept("Dosya konumu: " + target.getAbsolutePath());
        } catch (Exception ex) {
            feedbackConsumer.accept("Açılamadı (" + target.getAbsolutePath() + "): " + ex.getMessage());
        }
    }

    private void saveReceivedCopy(File source) {
        if (source == null || !source.isFile()) {
            feedbackConsumer.accept("Kaynak dosya bulunamadı.");
            return;
        }
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Alınan Dosyayı Farklı Kaydet");
        Path parentDir = IncomingFileReceiver.resolveIncomingDir().getParent();
        chooser.setSelectedFile(new File(parentDir != null ? parentDir.toFile() : source.getParentFile(), source.getName()));
        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            File dest = chooser.getSelectedFile();
            if (dest == null) {
                return;
            }
            transferExecutor.submit(() -> {
                try {
                    if (dest.getParentFile() != null) {
                        Files.createDirectories(dest.getParentFile().toPath());
                    }
                    Files.copy(source.toPath(), dest.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    SwingUtilities.invokeLater(() -> feedbackConsumer.accept("Kopyalandı: " + dest.getAbsolutePath()));
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> feedbackConsumer.accept("Kaydedilemedi: " + ex.getMessage()));
                }
            });
        }
    }

    public void shutdown() {
        transferExecutor.shutdownNow();
        incomingReceiver.shutdown();
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format("%.1f KB", kb);
        }
        double mb = kb / 1024.0;
        return String.format("%.2f MB", mb);
    }

    /**
     * Kareli arka plan dokulu, kesikli cerceveli ve surukleme tepkili ozel dosya birakma kutusu.
     */
    private static final class DropZonePanel extends JPanel {
        private static final int GRID_STEP = 18;
        private boolean dragActive = false;
        private boolean hovered = false;
        private boolean hasFile = false;

        DropZonePanel() {
            setOpaque(false);
        }

        void setDragActive(boolean dragActive) {
            this.dragActive = dragActive;
            repaint();
        }

        void setHovered(boolean hovered) {
            this.hovered = hovered;
            repaint();
        }

        void setHasFile(boolean hasFile) {
            this.hasFile = hasFile;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int w = getWidth();
            int h = getHeight();
            RoundRectangle2D box = new RoundRectangle2D.Float(1f, 1f, w - 3f, h - 3f, 20f, 20f);

            Color fill = dragActive
                    ? new Color(59, 130, 246, 26)
                    : (hovered ? new Color(36, 36, 42) : Theme.BG_INPUT);
            g2.setColor(fill);
            g2.fill(box);

            // Kareli arka plan deseni
            Shape oldClip = g2.getClip();
            g2.clip(box);
            g2.setColor(dragActive ? new Color(96, 165, 250, 28) : new Color(255, 255, 255, 11));
            g2.setStroke(new BasicStroke(1f));
            for (int x = GRID_STEP; x < w; x += GRID_STEP) {
                g2.drawLine(x, 0, x, h);
            }
            for (int y = GRID_STEP; y < h; y += GRID_STEP) {
                g2.drawLine(0, y, w, y);
            }
            g2.setClip(oldClip);

            // Kesikli kenarlik
            Color strokeColor = dragActive
                    ? Theme.ACCENT
                    : (hasFile ? Theme.SUCCESS : (hovered ? Theme.TEXT_MUTED : Theme.BORDER));
            g2.setColor(strokeColor);
            g2.setStroke(new BasicStroke(
                    1.6f,
                    BasicStroke.CAP_ROUND,
                    BasicStroke.JOIN_ROUND,
                    10f,
                    new float[]{7f, 6f},
                    0f
            ));
            g2.draw(box);

            g2.dispose();
            super.paintComponent(g);
        }
    }

    private static final class DropIconView extends JComponent {
        private boolean dragActive = false;
        private boolean hasFile = false;

        DropIconView() {
            setOpaque(false);
        }

        void setDragActive(boolean dragActive) {
            this.dragActive = dragActive;
            repaint();
        }

        void setHasFile(boolean hasFile) {
            this.hasFile = hasFile;
            repaint();
        }

        @Override
        public Dimension getPreferredSize() {
            int s = Theme.scaled(32);
            return new Dimension(s, s);
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int cx = getWidth() / 2;
            int cy = getHeight() / 2;
            Color iconColor = dragActive || hasFile ? Theme.ACCENT : Theme.TEXT_SECONDARY;
            if (hasFile && !dragActive) {
                iconColor = Theme.SUCCESS;
            }
            g2.setColor(iconColor);
            g2.setStroke(new BasicStroke(1.9f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            float sc = Math.min(getWidth(), getHeight()) / 32f;
            g2.translate(cx, cy);
            g2.scale(sc, sc);
            if (hasFile) {
                Path2D doc = new Path2D.Float();
                doc.moveTo(-8, -11);
                doc.lineTo(3, -11);
                doc.lineTo(9, -5);
                doc.lineTo(9, 11);
                doc.lineTo(-8, 11);
                doc.closePath();
                g2.draw(doc);
                g2.drawLine(3, -11, 3, -5);
                g2.drawLine(3, -5, 9, -5);
                g2.drawLine(-3, 2, 0, 5);
                g2.drawLine(0, 5, 5, -1);
            } else {
                g2.drawRoundRect(-12, -10, 24, 20, 6, 6);
                g2.drawLine(0, 5, 0, -5);
                g2.drawLine(-4, -1, 0, -5);
                g2.drawLine(4, -1, 0, -5);
            }
            g2.dispose();
        }
    }
}
