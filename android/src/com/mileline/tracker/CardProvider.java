package com.mileline.tracker;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

public final class CardProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri uri) {
        return "image/png";
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File card = resolveCard(uri);
        if (!"r".equals(mode) || card == null || !card.isFile()) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(card, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sortOrder) {
        File card = resolveCard(uri);
        if (card == null || !card.isFile()) return null;
        String[] columns = projection == null ? new String[]{
            OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE
        } : projection;
        MatrixCursor result = new MatrixCursor(columns, 1);
        MatrixCursor.RowBuilder row = result.newRow();
        for (String column : columns) {
            if (OpenableColumns.DISPLAY_NAME.equals(column)) row.add("mileline-achievement.png");
            else if (OpenableColumns.SIZE.equals(column)) row.add(card.length());
            else row.add(null);
        }
        return result;
    }

    private File resolveCard(Uri uri) {
        List<String> path = uri.getPathSegments();
        if (path.size() != 1 || !path.get(0).matches("card-[0-9a-f-]{36}\\.png")) return null;
        return new File(new File(getContext().getCacheDir(), "cards"), path.get(0));
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
