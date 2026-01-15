package com.example.notejump;

import android.content.ContentResolver;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.Menu;
import android.view.MenuItem;
import android.app.AlertDialog;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.PopupMenu;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.example.notejump.database.AppDatabase;
import com.example.notejump.models.Note;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import jp.wasabeef.richeditor.RichEditor;

public class NoteEditorActivity extends AppCompatActivity {
    private EditText editTextTitle;
    private RichEditor editTextContent;
    private Note currentNote;
    private AppDatabase database;
    private ExecutorService executorService;
    private boolean isNewNote = true;
    private boolean isNoteLoaded = false;
    private ActivityResultLauncher<Intent> imagePickerLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_note_editor);

        database = AppDatabase.getInstance(this);
        executorService = Executors.newSingleThreadExecutor();

        setSupportActionBar(findViewById(R.id.toolbar));
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        editTextTitle = findViewById(R.id.editTextTitle);
        editTextContent = findViewById(R.id.editTextContent);

        // Настройка RichEditor для работы с изображениями
        setupRichEditor();

        // Инициализация Activity Result Launcher для выбора изображений
        imagePickerLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    Uri imageUri = result.getData().getData();
                    if (imageUri != null) {
                        handleImageSelection(imageUri);
                    }
                }
            }
        );

        setupFormattingButtons();
        loadNote();

        editTextTitle.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (isNoteLoaded) {
                    saveNote();
                }
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });
    }

    private void loadNote() {
        int noteId = getIntent().getIntExtra("note_id", -1);

        if (noteId != -1) {
            executorService.execute(() -> {
                currentNote = database.noteDao().getNoteById(noteId);
                runOnUiThread(() -> {
                    if (currentNote != null) {
                        isNewNote = false;
                        editTextTitle.setText(currentNote.getTitle());
                        String content = currentNote.getContent();
                        if (content != null && !content.isEmpty()) {
                            editTextContent.setHtml(content);
                            // Настраиваем обработчики длительного нажатия и стили после загрузки контента
                            editTextContent.postDelayed(() -> {
                                applyBodyStyles();
                                applyImageStyles();
                                setupImageClickHandlers();
                                // Повторно применяем стили для надежности
                                editTextContent.postDelayed(() -> {
                                    applyBodyStyles();
                                }, 100);
                            }, 200);
                        }
                        applyFormatting();
                        isNoteLoaded = true;
                        invalidateOptionsMenu(); // Обновить меню после загрузки
                    }
                });
            });
        } else {
            currentNote = new Note();
            currentNote.setTitle("Новая заметка");
            isNoteLoaded = true; // Для новой заметки сразу помечаем как загруженную
        }
    }

    private void setupRichEditor() {
        // Добавляем CSS стили для ограничения ширины изображений и отступов
        editTextContent.setPlaceholder("Введите текст...");
        
        // Добавляем CSS стили для body, чтобы контент не прилегал к краям и не было горизонтальной прокрутки
        String cssJs = "javascript:(function() {" +
                "var style = document.createElement('style');" +
                "style.innerHTML = 'html, body { padding: 0 !important; margin: 0 !important; overflow-x: hidden !important; word-wrap: break-word !important; } " +
                "body * { max-width: 100% !important; box-sizing: border-box !important; word-wrap: break-word !important; }';" +
                "document.head.appendChild(style);" +
                "})();";
        editTextContent.evaluateJavascript(cssJs, null);
        
        // Добавляем JavaScript интерфейс для обработки длительного нажатия по изображениям
        try {
            Method getWebViewMethod = RichEditor.class.getDeclaredMethod("getWebView");
            getWebViewMethod.setAccessible(true);
            WebView webView = (WebView) getWebViewMethod.invoke(editTextContent);
            if (webView != null) {
                // Отключаем горизонтальную прокрутку в WebView
                webView.setHorizontalScrollBarEnabled(false);
                webView.setScrollBarStyle(View.SCROLLBARS_INSIDE_OVERLAY);
                
                webView.addJavascriptInterface(new ImageClickHandler(), "Android");
                
                // Отключаем стандартные действия WebView для изображений
                webView.setOnLongClickListener(v -> {
                    // Предотвращаем стандартное длительное нажатие WebView
                    return true;
                });
                
                // Блокируем фокус и клавиатуру при касании изображений
                webView.setOnTouchListener(new View.OnTouchListener() {
                    @Override
                    public boolean onTouch(View v, MotionEvent event) {
                        // При любом касании проверяем и скрываем клавиатуру, если нужно
                        if (event.getAction() == MotionEvent.ACTION_DOWN) {
                            // Проверяем через JavaScript синхронно
                            String js = "javascript:(function() {" +
                                    "var element = document.elementFromPoint(" + event.getX() + ", " + event.getY() + ");" +
                                    "if(element && element.tagName === 'IMG') {" +
                                    "  return 'IMG';" +
                                    "}" +
                                    "return 'OTHER';" +
                                    "})();";
                            
                            // Асинхронная проверка - скрываем клавиатуру в любом случае при касании изображения
                            webView.evaluateJavascript(js, result -> {
                                if (result != null && result.contains("IMG")) {
                                    // Это изображение - блокируем стандартное поведение
                                    runOnUiThread(() -> {
                                        webView.clearFocus();
                                        hideKeyboard();
                                    });
                                }
                            });
                        }
                        return false; // Разрешаем стандартную обработку для текста
                    }
                });
                
                // Предотвращаем появление клавиатуры при фокусе на изображении
                webView.setOnFocusChangeListener((v, hasFocus) -> {
                    if (hasFocus) {
                        // Проверяем, не на изображении ли фокус
                        String js = "javascript:(function() {" +
                                "var selection = window.getSelection();" +
                                "if(selection.rangeCount > 0) {" +
                                "  var range = selection.getRangeAt(0);" +
                                "  var node = range.startContainer;" +
                                "  while(node && node.nodeType !== 1) {" +
                                "    node = node.parentNode;" +
                                "  }" +
                                "  if(node && node.tagName === 'IMG') {" +
                                "    selection.removeAllRanges();" +
                                "    return true;" +
                                "  }" +
                                "}" +
                                "return false;" +
                                "})();";
                        webView.evaluateJavascript(js, null);
                    }
                });
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        
        // Настраиваем обработчик длительного нажатия по изображениям через JavaScript
        editTextContent.setOnTextChangeListener(new RichEditor.OnTextChangeListener() {
            @Override
            public void onTextChange(String text) {
                // Добавляем обработчик длительного нажатия по изображениям после загрузки контента
                setupImageClickHandlers();
            }
        });
    }

    private void applyBodyStyles() {
        // Применяем CSS стили для body, чтобы контент не прилегал к краям и не было горизонтальной прокрутки
        // Не добавляем padding, так как он уже задан в layout для RichEditor
        String js = "javascript:(function() {" +
                "try {" +
                "  if(document.body) {" +
                "    document.body.style.padding = '0';" +
                "    document.body.style.margin = '0';" +
                "    document.body.style.overflowX = 'hidden';" +
                "    document.body.style.wordWrap = 'break-word';" +
                "    document.body.style.maxWidth = '100%';" +
                "    document.body.style.width = '100%';" +
                "  }" +
                "  if(document.documentElement) {" +
                "    document.documentElement.style.overflowX = 'hidden';" +
                "    document.documentElement.style.width = '100%';" +
                "    document.documentElement.style.padding = '0';" +
                "    document.documentElement.style.margin = '0';" +
                "  }" +
                "  var contentEditable = document.querySelector('[contenteditable=\"true\"]');" +
                "  if(contentEditable) {" +
                "    contentEditable.style.overflowX = 'hidden';" +
                "    contentEditable.style.wordWrap = 'break-word';" +
                "    contentEditable.style.maxWidth = '100%';" +
                "    contentEditable.style.width = '100%';" +
                "    contentEditable.style.padding = '0';" +
                "    contentEditable.style.margin = '0';" +
                "  }" +
                "  var allElements = document.querySelectorAll('*');" +
                "  for(var i = 0; i < allElements.length; i++) {" +
                "    if(allElements[i].tagName !== 'IMG') {" +
                "      allElements[i].style.maxWidth = '100%';" +
                "      allElements[i].style.boxSizing = 'border-box';" +
                "      allElements[i].style.wordWrap = 'break-word';" +
                "      allElements[i].style.overflowX = 'hidden';" +
                "    }" +
                "  }" +
                "} catch(e) {" +
                "  console.error('Error applying body styles:', e);" +
                "}" +
                "})();";
        editTextContent.evaluateJavascript(js, null);
    }

    private void applyImageStyles() {
        // Применяем CSS стили ко всем изображениям
        String js = "javascript:(function() {" +
                "var images = document.getElementsByTagName('img');" +
                "for(var i = 0; i < images.length; i++) {" +
                "  if(!images[i].style.maxWidth) {" +
                "    images[i].style.maxWidth = '100%';" +
                "    images[i].style.height = 'auto';" +
                "    images[i].style.display = 'block';" +
                "    images[i].style.margin = '10px auto';" +
                "  }" +
                "}" +
                "})();";
        editTextContent.evaluateJavascript(js, null);
    }

    private void setupImageClickHandlers() {
        // JavaScript код для обработки длительного нажатия по изображениям
        // Полностью отключаем все стандартные действия и оставляем только меню
        String js = "javascript:(function() {" +
                "var images = document.getElementsByTagName('img');" +
                "for(var i = 0; i < images.length; i++) {" +
                "  if(!images[i].hasAttribute('data-longpress-handler')) {" +
                "    images[i].setAttribute('data-longpress-handler', 'true');" +
                "    var longPressTimer = null;" +
                "    var longPressDelay = 500;" +
                "    var startX = 0, startY = 0;" +
                "    var image = images[i];" +
                "    " +
                "    // Полностью отключаем стандартные действия изображения" +
                "    image.draggable = false;" +
                "    image.setAttribute('draggable', 'false');" +
                "    image.setAttribute('contenteditable', 'false');" +
                "    image.style.userSelect = 'none';" +
                "    image.style.webkitUserSelect = 'none';" +
                "    image.style.webkitTouchCallout = 'none';" +
                "    image.style.touchAction = 'none';" +
                "    image.style.pointerEvents = 'auto';" +
                "    image.style.cursor = 'pointer';" +
                "    " +
                "    // Блокируем все возможные события" +
                "    var blockAllEvents = function(e) {" +
                "      e.preventDefault();" +
                "      e.stopPropagation();" +
                "      e.stopImmediatePropagation();" +
                "      // Предотвращаем фокус" +
                "      if(document.activeElement) {" +
                "        document.activeElement.blur();" +
                "      }" +
                "      window.getSelection().removeAllRanges();" +
                "      return false;" +
                "    };" +
                "    " +
                "    // Блокируем все стандартные события" +
                "    ['click', 'mousedown', 'mouseup', 'mousemove', 'selectstart', " +
                "     'dragstart', 'drag', 'dragend', 'focus', 'focusin'].forEach(function(eventType) {" +
                "      image.addEventListener(eventType, blockAllEvents, true);" +
                "    });" +
                "    " +
                "    // Обработка touch событий для длительного нажатия" +
                "    image.addEventListener('touchstart', function(e) {" +
                "      e.preventDefault();" +
                "      e.stopPropagation();" +
                "      e.stopImmediatePropagation();" +
                "      var self = this;" +
                "      var touch = e.touches[0];" +
                "      startX = touch.clientX;" +
                "      startY = touch.clientY;" +
                "      " +
                "      // Блокируем фокус" +
                "      if(document.activeElement) {" +
                "        document.activeElement.blur();" +
                "      }" +
                "      window.getSelection().removeAllRanges();" +
                "      " +
                "      longPressTimer = setTimeout(function() {" +
                "        var src = self.src;" +
                "        var transform = self.style.transform || '';" +
                "        Android.onImageLongPress(src, transform);" +
                "        longPressTimer = null;" +
                "      }, longPressDelay);" +
                "      return false;" +
                "    }, {passive: false, capture: true});" +
                "    " +
                "    image.addEventListener('touchend', function(e) {" +
                "      e.preventDefault();" +
                "      e.stopPropagation();" +
                "      e.stopImmediatePropagation();" +
                "      if(longPressTimer) {" +
                "        clearTimeout(longPressTimer);" +
                "        longPressTimer = null;" +
                "      }" +
                "      // Блокируем фокус" +
                "      if(document.activeElement) {" +
                "        document.activeElement.blur();" +
                "      }" +
                "      window.getSelection().removeAllRanges();" +
                "      return false;" +
                "    }, {passive: false, capture: true});" +
                "    " +
                "    image.addEventListener('touchmove', function(e) {" +
                "      e.preventDefault();" +
                "      e.stopPropagation();" +
                "      e.stopImmediatePropagation();" +
                "      if(longPressTimer) {" +
                "        var touch = e.touches[0];" +
                "        var deltaX = Math.abs(touch.clientX - startX);" +
                "        var deltaY = Math.abs(touch.clientY - startY);" +
                "        // Если движение больше 10px, отменяем длительное нажатие" +
                "        if(deltaX > 10 || deltaY > 10) {" +
                "          clearTimeout(longPressTimer);" +
                "          longPressTimer = null;" +
                "        }" +
                "      }" +
                "      return false;" +
                "    }, {passive: false, capture: true});" +
                "    " +
                "    image.addEventListener('contextmenu', function(e) {" +
                "      e.preventDefault();" +
                "      e.stopPropagation();" +
                "      e.stopImmediatePropagation();" +
                "      var src = this.src;" +
                "      var transform = this.style.transform || '';" +
                "      Android.onImageLongPress(src, transform);" +
                "      return false;" +
                "    }, true);" +
                "  }" +
                "}" +
                "})();";
        
        editTextContent.evaluateJavascript(js, null);
    }

    // Класс для обработки длительного нажатия по изображениям из JavaScript
    private class ImageClickHandler {
        @android.webkit.JavascriptInterface
        public void onImageLongPress(String imageSrc, String currentTransform) {
            runOnUiThread(() -> {
                // Скрываем клавиатуру перед показом меню
                hideKeyboard();
                showImageContextMenu(imageSrc, currentTransform);
            });
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            View focusView = getCurrentFocus();
            if (focusView != null) {
                imm.hideSoftInputFromWindow(focusView.getWindowToken(), 0);
            }
            // Также пытаемся скрыть клавиатуру для WebView
            try {
                Method getWebViewMethod = RichEditor.class.getDeclaredMethod("getWebView");
                getWebViewMethod.setAccessible(true);
                WebView webView = (WebView) getWebViewMethod.invoke(editTextContent);
                if (webView != null) {
                    webView.clearFocus();
                    imm.hideSoftInputFromWindow(webView.getWindowToken(), 0);
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    private void setupFormattingButtons() {
        findViewById(R.id.btnBold).setOnClickListener(v -> editTextContent.setBold());
        findViewById(R.id.btnItalic).setOnClickListener(v -> editTextContent.setItalic());
        findViewById(R.id.btnUnderline).setOnClickListener(v -> editTextContent.setUnderline());

        findViewById(R.id.btnTextColor).setOnClickListener(v -> showColorPicker());
        findViewById(R.id.btnInsertImage).setOnClickListener(v -> insertImage());
    }

    private void applyFormatting() {
        if (currentNote != null) {
            editTextContent.setEditorFontColor(Color.parseColor(currentNote.getTextColor()));
        }
    }

    private void saveNote() {
        if (currentNote != null && isNoteLoaded) {
            String title = editTextTitle.getText().toString();
            String content = editTextContent.getHtml();
            
            // Не сохраняем пустые заметки (кроме новых, которые еще не имеют ID)
            if (title.trim().isEmpty() && (content == null || content.trim().isEmpty()) && isNewNote) {
                return;
            }
            
            currentNote.setTitle(title);
            currentNote.setContent(content != null ? content : "");

            executorService.execute(() -> {
                if (isNewNote) {
                    long id = database.noteDao().insert(currentNote);
                    currentNote.setId((int) id);
                    isNewNote = false;
                    runOnUiThread(() -> invalidateOptionsMenu()); // Обновить меню после сохранения
                } else {
                    database.noteDao().update(currentNote);
                }
            });
        }
    }

    private void showColorPicker() {
        // Предустановленные цвета
        final int[] colors = {
            Color.BLACK, Color.DKGRAY, Color.GRAY, Color.LTGRAY,
            Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW,
            Color.CYAN, Color.MAGENTA, Color.parseColor("#FF5722"), // Deep Orange
            Color.parseColor("#795548"), // Brown
            Color.parseColor("#9C27B0"), // Purple
            Color.parseColor("#3F51B5"), // Indigo
            Color.parseColor("#009688"), // Teal
            Color.parseColor("#4CAF50")  // Green
        };
        
        final String[] colorNames = {
            "Черный", "Темно-серый", "Серый", "Светло-серый",
            "Красный", "Зеленый", "Синий", "Желтый",
            "Голубой", "Пурпурный", "Оранжевый",
            "Коричневый", "Фиолетовый", "Индиго",
            "Бирюзовый", "Зеленый (светлый)"
        };
        
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Выберите цвет текста");
        
        // Создаем GridLayout для цветов
        GridLayout gridLayout = new GridLayout(this);
        gridLayout.setColumnCount(4);
        gridLayout.setPadding(16, 16, 16, 16);
        
        builder.setView(gridLayout);
        builder.setNegativeButton("Отмена", null);
        
        AlertDialog dialog = builder.create();
        
        for (int i = 0; i < colors.length; i++) {
            View colorView = new View(this);
            colorView.setBackgroundColor(colors[i]);
            GridLayout.LayoutParams params = new GridLayout.LayoutParams();
            params.width = 80;
            params.height = 80;
            params.setMargins(8, 8, 8, 8);
            colorView.setLayoutParams(params);
            
            final int color = colors[i];
            final String colorName = colorNames[i];
            colorView.setOnClickListener(v -> {
                // Применяем цвет только к выделенному тексту или следующему вводимому тексту
                editTextContent.setTextColor(color);
                Toast.makeText(this, "Цвет изменен: " + colorName, Toast.LENGTH_SHORT).show();
                dialog.dismiss(); // Закрываем диалог после выбора
            });
            
            gridLayout.addView(colorView);
        }
        
        dialog.show();
    }


    private void insertImage() {
        Intent intent = new Intent(Intent.ACTION_PICK);
        intent.setType("image/*");
        imagePickerLauncher.launch(intent);
    }

    private void handleImageSelection(Uri imageUri) {
        try {
            // Загружаем изображение из URI
            Bitmap bitmap = loadBitmapFromUri(imageUri);
            if (bitmap == null) {
                Toast.makeText(this, "Не удалось загрузить изображение", Toast.LENGTH_SHORT).show();
                return;
            }

            // Уменьшаем изображение если оно слишком большое
            Bitmap resizedBitmap = resizeBitmap(bitmap, 1024, 1024);
            if (bitmap != resizedBitmap) {
                bitmap.recycle();
            }

            // Конвертируем в base64 для вставки в RichEditor
            String base64Image = bitmapToBase64(resizedBitmap);
            if (base64Image != null) {
                // Вставляем изображение как base64 data URI с ограничением ширины
                String imageDataUri = "data:image/jpeg;base64," + base64Image;
                // Вставляем изображение с HTML разметкой для ограничения ширины
                String imageHtml = "<img src=\"" + imageDataUri + "\" style=\"max-width: 100%; height: auto; display: block; margin: 10px auto;\" />";
                // Используем evaluateJavascript для вставки HTML
                String insertJs = "javascript:(function() {" +
                    "var html = '" + imageHtml.replace("'", "\\'") + "';" +
                    "document.execCommand('insertHTML', false, html);" +
                    "})();";
                editTextContent.evaluateJavascript(insertJs, null);
                resizedBitmap.recycle();
                // Настраиваем обработчики кликов после вставки с небольшой задержкой
                editTextContent.postDelayed(() -> {
                    applyImageStyles();
                    setupImageClickHandlers();
                }, 100);
            } else {
                resizedBitmap.recycle();
                Toast.makeText(this, "Ошибка при обработке изображения", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            e.printStackTrace();
            Toast.makeText(this, "Ошибка при вставке изображения: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private Bitmap loadBitmapFromUri(Uri uri) {
        try {
            ContentResolver resolver = getContentResolver();
            InputStream inputStream = resolver.openInputStream(uri);
            if (inputStream == null) {
                return null;
            }
            
            // Загружаем изображение с учетом EXIF ориентации
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = false;
            Bitmap bitmap = BitmapFactory.decodeStream(inputStream, null, options);
            inputStream.close();
            
            // Исправляем ориентацию на основе EXIF данных
            if (bitmap != null) {
                bitmap = fixImageOrientation(uri, bitmap);
            }
            
            return bitmap;
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    private Bitmap fixImageOrientation(Uri uri, Bitmap bitmap) {
        try {
            ContentResolver resolver = getContentResolver();
            InputStream inputStream = resolver.openInputStream(uri);
            if (inputStream == null) {
                return bitmap;
            }

            ExifInterface exif = new ExifInterface(inputStream);
            int orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            inputStream.close();

            Matrix matrix = new Matrix();
            switch (orientation) {
                case ExifInterface.ORIENTATION_ROTATE_90:
                    matrix.postRotate(90);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_180:
                    matrix.postRotate(180);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_270:
                    matrix.postRotate(270);
                    break;
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                    matrix.postScale(-1, 1);
                    break;
                case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                    matrix.postScale(1, -1);
                    break;
                case ExifInterface.ORIENTATION_TRANSPOSE:
                    matrix.postRotate(90);
                    matrix.postScale(-1, 1);
                    break;
                case ExifInterface.ORIENTATION_TRANSVERSE:
                    matrix.postRotate(270);
                    matrix.postScale(-1, 1);
                    break;
                default:
                    return bitmap;
            }

            Bitmap rotatedBitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            bitmap.recycle();
            return rotatedBitmap;
        } catch (Exception e) {
            e.printStackTrace();
            return bitmap;
        }
    }

    private Bitmap resizeBitmap(Bitmap bitmap, int maxWidth, int maxHeight) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();

        if (width <= maxWidth && height <= maxHeight) {
            return bitmap;
        }

        float scaleWidth = ((float) maxWidth) / width;
        float scaleHeight = ((float) maxHeight) / height;
        float scale = Math.min(scaleWidth, scaleHeight);

        int newWidth = Math.round(width * scale);
        int newHeight = Math.round(height * scale);

        return Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true);
    }

    private String bitmapToBase64(Bitmap bitmap) {
        try {
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, outputStream);
            byte[] imageBytes = outputStream.toByteArray();
            outputStream.close();
            return Base64.encodeToString(imageBytes, Base64.NO_WRAP);
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    private void showImageContextMenu(String imageSrc, String currentTransform) {
        PopupMenu popupMenu = new PopupMenu(this, editTextContent);
        popupMenu.getMenu().add("Удалить изображение");
        popupMenu.getMenu().add("Повернуть на 90°");
        popupMenu.getMenu().add("Отразить по горизонтали");
        
        popupMenu.setOnMenuItemClickListener(item -> {
            String title = item.getTitle().toString();
            if (title.equals("Удалить изображение")) {
                deleteImage(imageSrc);
            } else if (title.equals("Повернуть на 90°")) {
                rotateImage(imageSrc, currentTransform, 90);
            } else if (title.equals("Отразить по горизонтали")) {
                flipImage(imageSrc, currentTransform);
            }
            return true;
        });
        
        popupMenu.show();
    }

    private void deleteImage(String imageSrc) {
        String js = "javascript:(function() {" +
                "var images = document.getElementsByTagName('img');" +
                "for(var i = 0; i < images.length; i++) {" +
                "  if(images[i].src === '" + imageSrc + "') {" +
                "    images[i].parentNode.removeChild(images[i]);" +
                "    break;" +
                "  }" +
                "}" +
                "})();";
        editTextContent.evaluateJavascript(js, null);
        saveNote();
    }

    private void rotateImage(String imageSrc, String currentTransform, int degrees) {
        // Извлекаем текущий угол поворота
        int currentRotation = 0;
        if (currentTransform.contains("rotate")) {
            try {
                String rotationStr = currentTransform.substring(
                    currentTransform.indexOf("rotate(") + 7,
                    currentTransform.indexOf("deg)")
                );
                currentRotation = Integer.parseInt(rotationStr.trim());
            } catch (Exception e) {
                // Игнорируем ошибки парсинга
            }
        }
        
        int newRotation = (currentRotation + degrees) % 360;
        String js = "javascript:(function() {" +
                "var images = document.getElementsByTagName('img');" +
                "for(var i = 0; i < images.length; i++) {" +
                "  if(images[i].src === '" + imageSrc + "') {" +
                "    images[i].style.transform = 'rotate(" + newRotation + "deg)';" +
                "    break;" +
                "  }" +
                "}" +
                "})();";
        editTextContent.evaluateJavascript(js, null);
        saveNote();
    }

    private void flipImage(String imageSrc, String currentTransform) {
        // Проверяем, есть ли уже отражение
        boolean isFlipped = currentTransform.contains("scaleX(-1)");
        String scaleX = isFlipped ? "scaleX(1)" : "scaleX(-1)";
        
        // Сохраняем поворот если есть
        String rotation = "";
        if (currentTransform.contains("rotate")) {
            try {
                String rotationStr = currentTransform.substring(
                    currentTransform.indexOf("rotate(") + 7,
                    currentTransform.indexOf("deg)")
                );
                rotation = "rotate(" + rotationStr.trim() + "deg) ";
            } catch (Exception e) {
                // Игнорируем ошибки парсинга
            }
        }
        
        String js = "javascript:(function() {" +
                "var images = document.getElementsByTagName('img');" +
                "for(var i = 0; i < images.length; i++) {" +
                "  if(images[i].src === '" + imageSrc + "') {" +
                "    images[i].style.transform = '" + rotation + scaleX + "';" +
                "    break;" +
                "  }" +
                "}" +
                "})();";
        editTextContent.evaluateJavascript(js, null);
        saveNote();
    }


    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_note_editor, menu);
        
        // Кнопки всегда видимы
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == android.R.id.home) {
            saveNote();
            finish();
            return true;
        } else if (id == R.id.menu_save) {
            saveNote();
            Toast.makeText(this, "Заметка сохранена", Toast.LENGTH_SHORT).show();
            return true;
        } else if (id == R.id.menu_delete) {
            deleteNote();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void deleteNote() {
        if (currentNote != null) {
            executorService.execute(() -> {
                database.noteDao().delete(currentNote);
                runOnUiThread(() -> {
                    Toast.makeText(this, "Заметка удалена", Toast.LENGTH_SHORT).show();
                    finish();
                });
            });
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Сохраняем только если заметка загружена и не является новой пустой заметкой
        if (isNoteLoaded && currentNote != null) {
            String title = editTextTitle.getText().toString();
            String content = editTextContent.getHtml();
            // Не сохраняем полностью пустые новые заметки
            if (!isNewNote || !title.trim().isEmpty() || (content != null && !content.trim().isEmpty())) {
                saveNote();
            }
        }
    }
}
