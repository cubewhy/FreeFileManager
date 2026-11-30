package dev.cubewhy.freefilemanager.backend;

import android.os.Bundle;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import dev.cubewhy.freefilemanager.backend.IRootSearchCallback;
import dev.cubewhy.freefilemanager.backend.IRootSearchCancellation;

interface IRootFsService {
    IBinder getFileSystemService();
    ParcelFileDescriptor list(String path);
    Bundle stat(String path);
    String readLink(String path);
    String createSymlink(String targetPath, String linkPath);
    String deletePath(String path);
    String movePath(String srcPath, String dstPath);
    String chmod(String path, int mode, boolean recursive);
    long[] diskUsage(String path);
    IRootSearchCancellation startSearch(
        String rootPath,
        boolean includeSubdirectories,
        boolean includeHidden,
        String nameQuery,
        String nameMatchMode,
        boolean nameMatchCase,
        String contentQuery,
        boolean contentUseRegex,
        boolean contentMatchCase,
        IRootSearchCallback callback
    );
}