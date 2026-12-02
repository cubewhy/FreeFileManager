package dev.cubewhy.freefilemanager.backend;

import android.os.ParcelFileDescriptor;

interface IShizukuFsService {
    void destroy() = 16777114;
    String[] listEntries(String path) = 1;
    boolean exists(String path) = 2;
    boolean createFile(String path) = 3;
    boolean createDirectory(String path) = 4;
    boolean deleteRecursive(String path) = 5;
    boolean rename(String srcPath, String dstPath) = 6;
    ParcelFileDescriptor openRead(String path) = 7;
    ParcelFileDescriptor openWrite(String path) = 8;
    String statEntry(String path) = 9;
    String chmod(String path, int mode, boolean recursive) = 10;
    long[] statvfs(String path) = 11;
    String installApkFromFd(in ParcelFileDescriptor pfd, long size, in String[] args) = 12;
    String uninstallPackage(String packageName) = 13;
    String readLink(String path) = 14;
    String createSymlink(String targetPath, String linkPath) = 15;
    String installApksFromFds(in ParcelFileDescriptor[] pfds, in long[] sizes, in String[] args) = 16;
}