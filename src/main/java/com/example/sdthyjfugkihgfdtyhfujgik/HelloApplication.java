package com.example.sdthyjfugkihgfdtyhfujgik;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.stage.DirectoryChooser;
import javafx.stage.Stage;
import java.io.File;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.SimpleDoubleProperty;
import javafx.beans.value.ChangeListener;

public class RAWToJPEGXRConverterFX extends Application {

    private final ExecutorService executor = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors());
    private List<File> rawFiles = new ArrayList<>();
    private int currentIndex = 0;
    private Image currentPreview;
    private ImageView imageView;
    private Slider exposureSlider;
    private ProgressBar progressBar;
    private final DoubleProperty lastExposureApplied = new SimpleDoubleProperty(Double.NaN);

    public static void main(String[] args) {
        launch(args);
    }

    @Override
    public void start(Stage primaryStage) {
        primaryStage.setTitle("RAW to JPEG XR Converter (FX + dcraw)");

        BorderPane root = new BorderPane();

        // Центральная панель с изображением
        imageView = new ImageView();
        imageView.setPreserveRatio(true);
        imageView.setFitWidth(600);
        VBox imageContainer = new VBox(imageView);
        imageContainer.setStyle("-fx-alignment: center; -fx-padding: 10;");
        root.setCenter(imageContainer);

        // Правая панель с настройками
        VBox controls = new VBox(10);
        controls.setStyle("-fx-padding: 10;");

        exposureSlider = new Slider(-2.0, 2.0, 0.0); // Диапазон для экспозиции
        Button loadButton = new Button("Load RAW Files");
        Button startButton = new Button("Start Batch Conversion");
        Button nextButton = new Button("Next");
        Button prevButton = new Button("Previous");

        progressBar = new ProgressBar();
        progressBar.setVisible(false);
        VBox progressBox = new VBox(progressBar);
        progressBox.setVisible(false);

        loadButton.setOnAction(e -> loadRAWFiles());
        startButton.setOnAction(e -> startBatchConversion());
        nextButton.setOnAction(e -> navigateImage(1));
        prevButton.setOnAction(e -> navigateImage(-1));

        // Слушатель для обновления превью при изменении слайдера
        // Используем ChangeListener с задержкой для избежания частых обновлений
        ChangeListener<Number> exposureListener = (obs, oldVal, newVal) -> {
            if (!rawFiles.isEmpty()) {
                // Запускаем задачу на обновление превью в фоновом потоке
                // Отменяем предыдущую задачу, если она еще не началась
                // (это не так легко сделать с простыми Runnable, но можно с ScheduledExecutorService)
                // Для простоты, обновляем превью при каждом изменении, но в фоне
                double newExposureValue = newVal.doubleValue();
                lastExposureApplied.set(newExposureValue); // Запоминаем последнее значение

                Platform.runLater(() -> {
                    // Обновляем превью в фоновом потоке
                    executor.submit(() -> {
                        Image updatedPreview = DcrawProcessor.loadRawWithExposure(rawFiles.get(currentIndex).getAbsolutePath(), newExposureValue);
                        // Проверяем, не изменилось ли значение экспозиции пока мы обрабатывали
                        if (updatedPreview != null && lastExposureApplied.get() == newExposureValue) {
                            final Image finalImage = updatedPreview;
                            Platform.runLater(() -> {
                                imageView.setImage(finalImage);
                                System.out.println("Preview updated with exposure: " + newExposureValue);
                            });
                        }
                    });
                });
            }
        };
        exposureSlider.valueProperty().addListener(exposureListener);

        controls.getChildren().addAll(
                new Label("Exposure"), exposureSlider,
                loadButton, startButton,
                new HBox(5, prevButton, nextButton),
                progressBox
        );

        root.setRight(controls);

        Scene scene = new Scene(root, 900, 600);
        primaryStage.setScene(scene);
        primaryStage.show();
    }

    private void loadRAWFiles() {
        DirectoryChooser directoryChooser = new DirectoryChooser();
        directoryChooser.setTitle("Select Folder with RAW Files");
        File selectedDirectory = directoryChooser.showDialog(null);
        if (selectedDirectory != null) {
            rawFiles = new ArrayList<>();
            File[] files = selectedDirectory.listFiles((dir, name) ->
                    name.toLowerCase().endsWith(".cr2") ||
                            name.toLowerCase().endsWith(".dng") ||
                            name.toLowerCase().endsWith(".cr3") ||
                            name.toLowerCase().endsWith(".nef") ||
                            name.toLowerCase().endsWith(".orf")
            );
            if (files != null) {
                for (File file : files) {
                    rawFiles.add(file);
                }
            }
            currentIndex = 0;
            if (!rawFiles.isEmpty()) {
                loadCurrentImage();
            }
        }
    }

    private void loadCurrentImage() {
        if (currentIndex >= 0 && currentIndex < rawFiles.size()) {
            File currentFile = rawFiles.get(currentIndex);
            // В реальном приложении: загрузка RAW через dcraw и применение текущей экспозиции
            executor.submit(() -> {
                Image loadedImage = DcrawProcessor.loadRawWithExposure(currentFile.getAbsolutePath(), exposureSlider.getValue());
                final Image finalImage = loadedImage;
                Platform.runLater(() -> {
                    if (finalImage != null) {
                        imageView.setImage(finalImage);
                        currentPreview = finalImage; // Обновляем текущий превью
                    } else {
                        imageView.setImage(null); // Показываем пустое изображение при ошибке
                        currentPreview = null;
                    }
                });
            });
        }
    }

    private void navigateImage(int direction) {
        int newIndex = currentIndex + direction;
        if (newIndex >= 0 && newIndex < rawFiles.size()) {
            currentIndex = newIndex;
            loadCurrentImage();
        }
    }

    private void startBatchConversion() {
        if (rawFiles.isEmpty()) {
            showAlert("Please load RAW files first.");
            return;
        }

        VBox progressBox = (VBox) ((BorderPane) imageView.getParent().getParent()).getRight().getChildren().get(4);
        ProgressBar bar = (ProgressBar) progressBox.getChildren().get(0);
        bar.setVisible(true);
        progressBox.setVisible(true);

        AtomicInteger completedTasks = new AtomicInteger(0);
        for (File file : rawFiles) {
            executor.submit(() -> {
                try {
                    // Псевдокод: processFileWithDcrawAndSaveAsJXR(file, exposureSlider.getValue());
                    // Реально: вызвать dcraw, применить экспозицию, сохранить как JPEG XR
                    Thread.sleep(500); // Имитация обработки
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                int completed = completedTasks.incrementAndGet();
                Platform.runLater(() -> {
                    bar.setProgress((double) completed / rawFiles.size());
                    bar.setText("Processing file " + completed + " of " + rawFiles.size());
                });
            });
        }

        // Ждем завершения всех задач
        executor.shutdown();
        try {
            executor.awaitTermination(1, TimeUnit.HOURS); // Долгое ожидание
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        Platform.runLater(() -> {
            bar.setProgress(1.0);
            bar.setText("Conversion completed!");
            showAlert("Batch conversion finished.");
        });
    }

    private void showAlert(String message) {
        Platform.runLater(() -> {
            Alert alert = new Alert(Alert.AlertType.INFORMATION);
            alert.setTitle("Information");
            alert.setHeaderText(null);
            alert.setContentText(message);
            alert.showAndWait();
        });
    }

    @Override
    public void stop() throws Exception {
        super.stop();
        executor.shutdown();
        try {
            if (!executor.awaitTermination(60, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
        }
    }
}