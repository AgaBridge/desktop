package agabridge.ui;

import agabridge.service.IncomingFileReceiver;
import agabridge.service.SyncTransport;
import agabridge.service.TransferHistoryStore;
import agabridge.service.TransferHistoryStore.Direction;
import agabridge.service.TransferHistoryStore.Entry;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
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
import java.awt.geom.RoundRectangle2D;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import java.awt.FileDialog;
import java.awt.Frame;
import java.awt.GridBagLayout;
import java.awt.GridBagConstraints;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;

/**
 * Dosya Aktarimi sayfasi: kareli ve kesikli cizgili surukle-birak alani ile dosya gonderir.
 */
public class FilesView extends JPanel {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private final SyncTransport transport;
    private final Consumer<String> feedbackConsumer;
    private final ExecutorService transferExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "agabridge-file-sender");
        t.setDaemon(true);
        return t;
    });
    private final IncomingFileReceiver incomingReceiver;

    private final TransferHistoryStore historyStore;
    private File selectedFile;
    private boolean transferring = false;

    private DropZonePanel dropZone;
    private Karo.History history;
    private JLabel selectedFileLabel;
    private JLabel selectedSizeLabel;
    private StyledButton removeFileBtn;
    private StyledButton chooseBtn;
    private StyledButton sendBtn;
    private JProgressBar progressBar;
    private java.util.function.IntConsumer progressListener = value -> {};

    void setProgressListener(java.util.function.IntConsumer listener) {
        progressListener = listener;
    }

    private void showProgress(boolean active) {
        progressBar.setVisible(active);
        progressListener.accept(active ? progressBar.getValue() : -1);
    }
    private JPanel historyListPanel;

    public FilesView(SyncTransport transport, Consumer<String> feedbackConsumer) {
        this(transport, feedbackConsumer, new TransferHistoryStore());
    }

    FilesView(SyncTransport transport, Consumer<String> feedbackConsumer, TransferHistoryStore historyStore) {
        this.transport = transport;
        this.feedbackConsumer = feedbackConsumer;
        this.historyStore = historyStore;
        this.incomingReceiver = new IncomingFileReceiver(createIncomingListener());

        setOpaque(false);
        setLayout(new BorderLayout(0, 14));
        setBorder(new EmptyBorder(4, 22, 20, 22));

        JPanel sender = Karo.stack(Karo.hero(Lang.text("Dosyalar", "Files"), Lang.text("Telefona dosya gönder", "Send a file to phone"), "files"), buildSenderCard());
        add(Karo.columns(sender, buildHistorySection(), .43, 780));
    }

    private IncomingFileReceiver.Listener createIncomingListener() {
        return new IncomingFileReceiver.Listener() {
            @Override
            public void onTransferStarted(String fileName, long expectedBytes) {
                SwingUtilities.invokeLater(() -> {
                    if (!transferring) {
                        progressBar.setValue(0);
                        progressBar.setString(Lang.text("Alınıyor: ", "Receiving: ") + fileName + " (%0)");
                        showProgress(true);
                    }
                    feedbackConsumer.accept(Lang.text("Telefondan dosya alınıyor: ", "Receiving file from phone: ") + fileName);
                });
            }

            @Override
            public void onTransferProgress(String fileName, long receivedBytes, long expectedBytes, int percent) {
                SwingUtilities.invokeLater(() -> {
                    if (!transferring) {
                        progressBar.setValue(percent);
                        progressBar.setString(Lang.text("Alınıyor: ", "Receiving: ") + fileName + " (" + percent + "% • "
                                + formatSize(receivedBytes) + " / " + formatSize(expectedBytes) + ")");
                        showProgress(true);
                    }
                });
            }

            @Override
            public void onTransferCompleted(String fileName, long finalBytes, Path savedPath, boolean success) {
                boolean logged = saveHistoryRecord(new Entry(fileName, finalBytes, Direction.INCOMING,
                        success ? Lang.text("Tamamlandı", "Completed") : Lang.text("Başarısız", "Failed"), System.currentTimeMillis(), success ? savedPath : null));
                SwingUtilities.invokeLater(() -> {
                    if (!transferring) {
                        showProgress(false);
                    }
                    refreshHistory();
                    String message = success
                            ? fileName + " kaydedildi: " + savedPath
                            : fileName + Lang.text(" kaydedilirken hata oluştu.", " could not be saved.");
                    feedbackConsumer.accept(message + (logged ? "" : Lang.text(" Aktarım geçmişi diske yazılamadı.", " Could not save transfer history.")));
                });
            }

            @Override
            public void onTransferError(String message) {
                SwingUtilities.invokeLater(() -> {
                    if (!transferring) {
                        showProgress(false);
                    }
                    feedbackConsumer.accept(message);
                });
            }

            @Override
            public void onTransfersCanceled() {
                SwingUtilities.invokeLater(() -> {
                    if (!transferring) {
                        showProgress(false);
                    }
                });
            }
        };
    }

    private boolean saveHistoryRecord(Entry record) {
        try {
            historyStore.append(record);
            return true;
        } catch (java.io.IOException ex) {
            System.err.println(Lang.text("Aktarım geçmişi kaydedilemedi: ", "Could not save transfer history: ") + ex.getMessage());
            return false;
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

        dropZone = new DropZonePanel();
        dropZone.setLayout(new GridBagLayout());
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

        JComponent upload = Karo.art("files", 112, 86);

        selectedFileLabel = new JLabel(Lang.text("Dosyayı buraya bırak", "Drop a file here"), SwingConstants.CENTER);
        selectedFileLabel.putClientProperty("html.disable", Boolean.TRUE);
        selectedFileLabel.setFont(Theme.FONT_BODY_BOLD);
        selectedFileLabel.setForeground(Theme.TEXT_PRIMARY);
        selectedFileLabel.setMinimumSize(new Dimension(0, 0));

        selectedSizeLabel = new JLabel(Lang.text("veya seçmek için tıkla", "or click to browse"), SwingConstants.CENTER);
        selectedSizeLabel.putClientProperty("html.disable", Boolean.TRUE);
        selectedSizeLabel.setFont(Theme.FONT_SMALL);
        selectedSizeLabel.setForeground(Theme.TEXT_MUTED);
        selectedSizeLabel.setMinimumSize(new Dimension(0, 0));

        removeFileBtn = new StyledButton(Lang.text("Seçimi kaldır", "Clear selection"), Theme.BG_CARD_ALT, Theme.DANGER_HOVER, Theme.TEXT_PRIMARY, 10, Theme.FONT_SMALL, Theme.BORDER);
        removeFileBtn.setMargin(new Insets(4, 12, 4, 12));
        removeFileBtn.setMinHeight(28);
        removeFileBtn.setVisible(false);
        removeFileBtn.addActionListener(e -> clearSelectedFile());

        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(4, 0, 4, 0);
        dropZone.add(upload, c);
        dropZone.add(selectedFileLabel, c);
        dropZone.add(selectedSizeLabel, c);
        c.fill = GridBagConstraints.NONE;
        dropZone.add(removeFileBtn, c);

        if (!java.awt.GraphicsEnvironment.isHeadless()) {
            new DropTarget(dropZone, new DropTargetAdapter() {
                @Override
                public void dragEnter(DropTargetDragEvent dtde) {
                    dropZone.setDragActive(true);
                }

                @Override
                public void dragExit(DropTargetEvent dte) {
                    dropZone.setDragActive(false);
                }

                @Override
                public void drop(DropTargetDropEvent dtde) {
                    dropZone.setDragActive(false);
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
        showProgress(false);
        progressBar.setBackground(Theme.BG_INPUT);
        progressBar.setForeground(Theme.ACCENT);
        progressBar.setBorder(BorderFactory.createLineBorder(Theme.BORDER));

        JPanel actions = new JPanel(new java.awt.GridLayout(1, 2, 8, 0));
        actions.setOpaque(false);

        chooseBtn = new StyledButton(Lang.text("Dosya seç", "Choose file"), Theme.BG_CARD_ALT, Theme.BORDER, Theme.TEXT_PRIMARY, 10, Theme.FONT_SMALL, Theme.BORDER);
        chooseBtn.addActionListener(e -> openFileChooser());

        sendBtn = new StyledButton(Lang.text("Gönder", "Send"), Theme.ACCENT, Theme.ACCENT_HOVER, Theme.PILL_ACTIVE_FG, 10, Theme.FONT_SMALL);
        sendBtn.setEnabled(false);
        sendBtn.addActionListener(e -> startSend());

        actions.add(chooseBtn);
        actions.add(sendBtn);

        JPanel southBox = new JPanel(new BorderLayout(0, 10));
        southBox.setOpaque(false);
        southBox.add(progressBar, BorderLayout.NORTH);
        southBox.add(actions, BorderLayout.SOUTH);


        card.add(dropZone, BorderLayout.CENTER);
        card.add(southBox, BorderLayout.SOUTH);
        return card;
    }

    private JPanel buildHistorySection() {
        JPanel section = Karo.card(new BorderLayout(0, 15));
        section.setOpaque(false);

        JPanel headRow = new JPanel(new BorderLayout(12, 0));
        headRow.setOpaque(false);

        JLabel title = new JLabel(Lang.text("Aktarım geçmişi", "Transfer history"));
        title.setFont(Theme.FONT_SECTION);
        title.setForeground(Theme.TEXT_PRIMARY);

        Path incomingDir = IncomingFileReceiver.resolveIncomingDir();
        JLabel savePathInfo = new JLabel(Lang.text("Klasörü aç  ↗", "Open folder  ↗"), SwingConstants.RIGHT);
        savePathInfo.putClientProperty("html.disable", Boolean.TRUE);
        savePathInfo.setFont(Theme.FONT_SMALL);
        savePathInfo.setForeground(Theme.TEXT_MUTED);
        savePathInfo.setMinimumSize(new Dimension(0, 0));
        savePathInfo.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        savePathInfo.setToolTipText(Lang.text("Gelen dosyalar klasörünü aç: ", "Open received files folder: ") + incomingDir);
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

        history = new Karo.History(historyListPanel, "files", Lang.text("Aktarım yok", "No transfers"), Lang.text("Gönderilen ve alınan dosyalar burada görünür.", "Sent and received files appear here."));
        section.add(headRow, BorderLayout.NORTH);
        section.add(history, BorderLayout.CENTER);
        refreshHistory();
        return section;
    }

    private void openIncomingDirectory() {
        try {
            Path dir = IncomingFileReceiver.resolveIncomingDir();
            Files.createDirectories(dir);
            openReceivedTarget(dir.toFile(), false);
        } catch (Exception ex) {
            feedbackConsumer.accept(Lang.text("Klasör açılamadı: ", "Cannot open folder: ") + ex.getMessage());
        }
    }

    void openFileChooser() {
        if (transferring) return;
        File chosen = chooseFile(Lang.text("Gönderilecek dosyayı seç", "Choose a file to send"), FileDialog.LOAD, null);
        if (chosen != null && chosen.isFile()) {
            setSelectedFile(chosen);
        }
    }

    private File chooseFile(String title, int mode, File initial) {
        FileDialog dialog = new FileDialog((Frame) SwingUtilities.getWindowAncestor(this), title, mode);
        try {
            if (initial != null) {
                dialog.setDirectory(initial.getParent());
                dialog.setFile(initial.getName());
            }
            dialog.setVisible(true);
            return dialog.getFile() == null ? null : new File(dialog.getDirectory(), dialog.getFile());
        } finally {
            dialog.dispose();
        }
    }

    private void setSelectedFile(File file) {
        this.selectedFile = file;
        dropZone.setHasFile(true);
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
        selectedFileLabel.setText(Lang.text("Dosyayı buraya bırak", "Drop a file here"));
        selectedFileLabel.setToolTipText(null);
        selectedSizeLabel.setText(Lang.text("veya seçmek için tıkla", "or click to browse"));
        selectedSizeLabel.setToolTipText(null);
        removeFileBtn.setVisible(false);
        sendBtn.setEnabled(false);
        feedbackConsumer.accept(Lang.text("Seçili dosya kaldırıldı.", "Selected file removed."));
    }

    private void startSend() {
        if (transferring || selectedFile == null) {
            return;
        }
        if (!transport.getState().connected()) {
            feedbackConsumer.accept(Lang.text("Dosya göndermek için önce telefona bağlanın.", "Connect your phone before sending a file."));
            return;
        }

        final File targetFile = selectedFile;
        transferring = true;
        chooseBtn.setEnabled(false);
        removeFileBtn.setEnabled(false);
        sendBtn.setEnabled(false);
        progressBar.setValue(0);
        progressBar.setString(Lang.text("Başlatılıyor...", "Starting..."));
        showProgress(true);

        transferExecutor.submit(() -> {
            var result = transport.sendFile(targetFile, (sent, total) -> {
                int pct = total <= 0 ? 0 : (int) Math.min(99, (sent * 100L) / total);
                SwingUtilities.invokeLater(() -> {
                    progressBar.setValue(pct);
                    progressListener.accept(pct);
                    progressBar.setString(pct + "%  (" + formatSize(sent) + " / " + formatSize(total) + ")");
                });
            });

            boolean logged = saveHistoryRecord(new Entry(targetFile.getName(), targetFile.length(), Direction.OUTGOING,
                    switch (result) {
                        case SAVED -> Lang.text("Tamamlandı", "Completed");
                        case UNCONFIRMED -> Lang.text("Onay alınamadı", "No confirmation received");
                        case REJECTED -> Lang.text("Karşı cihaz kaydedemedi", "Other device could not save");
                        case SEND_FAILED -> Lang.text("Gönderilemedi", "Send failed");
                    }, System.currentTimeMillis(), null));
            SwingUtilities.invokeLater(() -> {
                transferring = false;
                chooseBtn.setEnabled(true);
                removeFileBtn.setEnabled(true);
                sendBtn.setEnabled(selectedFile != null);
                showProgress(false);

                refreshHistory();
                if (!logged) feedbackConsumer.accept(Lang.text("Aktarım geçmişi diske yazılamadı.", "Could not save transfer history."));
            });
        });
    }

    private void refreshHistory() {
        List<Entry> records;
        try {
            records = historyStore.snapshot();
        } catch (java.io.IOException ex) {
            System.err.println(Lang.text("Aktarım geçmişi okunamadı: ", "Could not read transfer history: ") + ex.getMessage());
            return;
        }
        historyListPanel.removeAll();
        history.showRows(!records.isEmpty());
        if (!records.isEmpty()) {
            for (Entry rec : records) {
                historyListPanel.add(buildRecordRow(rec));
                historyListPanel.add(Box.createVerticalStrut(6));
            }
        }
        historyListPanel.revalidate();
        historyListPanel.repaint();
    }

    private JPanel buildRecordRow(Entry rec) {
        RoundedPanel row = new RoundedPanel(16, Theme.BG_INPUT, null, new BorderLayout(0, 8));
        row.setBorder(new EmptyBorder(8, 12, 8, 12));

        JPanel topLine = new JPanel(new BorderLayout(10, 0));
        topLine.setOpaque(false);

        boolean received = rec.direction() == Direction.INCOMING;
        RoundedPanel badge = new RoundedPanel(
                8,
                received ? Theme.PHONE_BADGE_BG : Theme.DESKTOP_BADGE_BG,
                null,
                new FlowLayout(FlowLayout.LEFT, 8, 3)
        );
        JLabel badgeText = new JLabel(received ? Lang.text("Alındı", "Received") : Lang.text("Giden", "Sent"));
        badgeText.setFont(Theme.FONT_SMALL);
        badgeText.setForeground(received ? Theme.PHONE_BADGE_FG : Theme.DESKTOP_BADGE_FG);
        badge.add(badgeText);

        JPanel westWrap = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        westWrap.setOpaque(false);
        westWrap.add(badge);

        String fullName = rec.fileName() + "  (" + formatSize(rec.bytes()) + ")";
        JLabel nameLabel = new JLabel(fullName);
        nameLabel.putClientProperty("html.disable", Boolean.TRUE);
        nameLabel.setFont(Theme.FONT_BODY);
        nameLabel.setForeground(Theme.TEXT_PRIMARY);
        nameLabel.setToolTipText(fullName);
        nameLabel.setMinimumSize(new Dimension(0, 0));

        // Both spellings exist in transfer histories written by earlier versions.
        String status = switch (rec.status()) {
            case "Completed", "Tamamlandı" -> Lang.text("Tamamlandı", "Completed");
            case "Failed", "Başarısız" -> Lang.text("Başarısız", "Failed");
            case "Onay alınamadı", "No confirmation received" -> Lang.text("Onay alınamadı", "No confirmation received");
            case "Karşı cihaz kaydedemedi", "Other device could not save" -> Lang.text("Karşı cihaz kaydedemedi", "Other device could not save");
            case "Gönderilemedi", "Send failed" -> Lang.text("Gönderilemedi", "Send failed");
            default -> rec.status();
        };
        JLabel metaLabel = new JLabel(status + " • " + TIME_FORMAT.format(Instant.ofEpochMilli(rec.epochMs())));
        metaLabel.setFont(Theme.FONT_SMALL);
        metaLabel.setForeground(Lang.text("Tamamlandı", "Completed").equals(status) ? Theme.SUCCESS : Theme.DANGER);

        topLine.add(westWrap, BorderLayout.WEST);
        row.add(nameLabel, BorderLayout.NORTH);
        topLine.add(metaLabel, BorderLayout.EAST);

        row.add(topLine, BorderLayout.CENTER);

        File receivedFile = rec.receivedPath() == null ? null : rec.receivedPath().toFile();
        if (received && receivedFile != null && receivedFile.isFile()) {
            JPanel actionBar = new JPanel(new WrapLayout(FlowLayout.RIGHT, 6, 2));
            actionBar.setOpaque(false);
            int btnH = Math.max(24, Theme.scaled(24));
            Insets btnIns = new Insets(Theme.scaled(3), Theme.scaled(9), Theme.scaled(3), Theme.scaled(9));

            StyledButton openFileBtn = new StyledButton(Lang.text("Aç", "Open"), Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.TEXT_PRIMARY, 8, Theme.FONT_SMALL, Theme.BORDER);
            openFileBtn.setMinHeight(btnH);
            openFileBtn.setMargin(btnIns);
            openFileBtn.addActionListener(e -> openReceivedTarget(receivedFile, false));
            actionBar.add(openFileBtn);

            StyledButton saveAsBtn = new StyledButton(Lang.text("Kaydet", "Save"), Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.SUCCESS, 8, Theme.FONT_SMALL, Theme.BORDER);
            saveAsBtn.setMinHeight(btnH);
            saveAsBtn.setMargin(btnIns);
            saveAsBtn.addActionListener(e -> saveReceivedCopy(receivedFile));
            actionBar.add(saveAsBtn);

            StyledButton folderBtn = new StyledButton(Lang.text("Klasör", "Folder"), Theme.BG_INPUT, Theme.BG_CARD_ALT, Theme.ACCENT, 8, Theme.FONT_SMALL, Theme.BORDER);
            folderBtn.setMinHeight(btnH);
            folderBtn.setMargin(btnIns);
            folderBtn.addActionListener(e -> openReceivedTarget(receivedFile, true));
            actionBar.add(folderBtn);

            row.add(actionBar, BorderLayout.SOUTH);
        } else if (received && receivedFile != null) {
            JLabel missing = new JLabel(Lang.text("Dosya artık bu konumda değil.", "File no longer here."));
            missing.setFont(Theme.FONT_SMALL);
            missing.setForeground(Theme.TEXT_MUTED);
            row.add(missing, BorderLayout.SOUTH);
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
        incomingReceiver.handleEnd(payload, transport.fileReceiptSender());
    }

    public void cancelIncomingTransfers() {
        incomingReceiver.cancelAll();
    }

    private void openReceivedTarget(File file, boolean openFolderOnly) {
        if (file == null || !file.exists()) {
            feedbackConsumer.accept(Lang.text("Dosya bulunamadı.", "File not found."));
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
            feedbackConsumer.accept(Lang.text("Dosya konumu: ", "File location: ") + target.getAbsolutePath());
        } catch (Exception ex) {
            feedbackConsumer.accept(Lang.text("Açılamadı (", "Could not open (") + target.getAbsolutePath() + "): " + ex.getMessage());
        }
    }

    private void saveReceivedCopy(File source) {
        if (source == null || !source.isFile()) {
            feedbackConsumer.accept(Lang.text("Kaynak dosya bulunamadı.", "Source file not found."));
            return;
        }
        Path parentDir = IncomingFileReceiver.resolveIncomingDir().getParent();
        File initial = new File(parentDir != null ? parentDir.toFile() : source.getParentFile(), source.getName());
        File dest = chooseFile(Lang.text("Farklı kaydet", "Save as"), FileDialog.SAVE, initial);
        if (dest != null) {
            transferExecutor.submit(() -> {
                try {
                    if (dest.getParentFile() != null) {
                        Files.createDirectories(dest.getParentFile().toPath());
                    }
                    Files.copy(source.toPath(), dest.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    SwingUtilities.invokeLater(() -> feedbackConsumer.accept(Lang.text("Kopyalandı: ", "Copied: ") + dest.getAbsolutePath()));
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> feedbackConsumer.accept(Lang.text("Kaydedilemedi: ", "Could not save: ") + ex.getMessage()));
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
            RoundRectangle2D box = new RoundRectangle2D.Float(1f, 1f, w - 3f, h - 3f, 36f, 36f);

            Color fill = dragActive
                    ? new Color(255, 171, 119, 26)
                    : (hovered ? Theme.BG_CARD_ALT : Theme.BG_INPUT);
            g2.setColor(fill);
            g2.fill(box);

            // Kareli arka plan deseni
            Shape oldClip = g2.getClip();
            g2.clip(box);
            g2.setColor(dragActive ? new Color(255, 171, 119, 28) : new Color(255, 255, 255, 11));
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

}
