package com.example.notejump;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.notejump.adapters.NotesAdapter;
import com.example.notejump.database.AppDatabase;
import com.example.notejump.models.Note;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private RecyclerView notesRecyclerView;
    private NotesAdapter notesAdapter;
    private List<Note> notesList;
    private AppDatabase database;
    private ExecutorService executorService;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        database = AppDatabase.getInstance(this);
        executorService = Executors.newSingleThreadExecutor();

        notesRecyclerView = findViewById(R.id.notesRecyclerView);
        notesRecyclerView.setLayoutManager(new GridLayoutManager(this, 2));

        FloatingActionButton fabAddNote = findViewById(R.id.fabAddNote);

        fabAddNote.setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, NoteEditorActivity.class);
            startActivity(intent);
        });

        loadNotes();
    }

    private void loadNotes() {
        executorService.execute(() -> {
            notesList = database.noteDao().getAllNotes();
            runOnUiThread(() -> {
                notesAdapter = new NotesAdapter(notesList, note -> {
                    Intent intent = new Intent(MainActivity.this, NoteEditorActivity.class);
                    intent.putExtra("note_id", note.getId());
                    startActivity(intent);
                });
                notesRecyclerView.setAdapter(notesAdapter);
            });
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadNotes();
    }
}
