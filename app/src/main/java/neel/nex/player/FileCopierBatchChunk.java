package neel.nex.player;

import android.app.Activity;


import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;

import jcifs.smb.SmbFile;

/**
 * v2.4-phone: copy ONE file to another folder — every direction:
 * Internal -> SMB / OTG / Internal, SMB -> Internal / OTG / SMB,
 * OTG -> Internal / SMB / OTG. Files only, one at a time, always
 * with the destination picked by the user (BrowserActivity in pick
 * mode) and a conflict ask when the name already exists.
 *
 * What VLC itself has (cloned vlc-android source, read before
 * writing this): VLC has NO file-copy flow — its browser only
 * deletes (ConfirmDeleteDialog, then medialibrary / FileUtils),
 * and its FilePickerActivity only PICKS a path. So there is
 * nothing to port here; the engines are the ones this app already
 * owns, the same two as delete (v2.2):
 *   - local / OTG sides: plain buffered streams on the mounted
 *     filesystem paths (FileInputStream -> FileOutputStream).
 *   - SMB sides: JCIFS-ng streams — SmbFile.getInputStream() to
 *     read, SmbFile.getOutputStream() to write — with the SAME
 *     saved-login resolution as delete/APK install (passed-in
 *     login first, then the saved login in Prefs — never guest).
 * Every direction is just a stream copy between those two engines;
 * the bytes always flow through the phone (no server-side copy).
 *
 * Purely additive: nothing in the browser, player or history is
 * changed except through the callbacks below. A copy never
 * overwrites silently, never leaves a partial file behind, and
 * never touches the app's own files.
 */
/** Chunk of FileCopier — split for size only; behavior identical to the
 *  original single file. See FileCopier for the assembled class. */
abstract class FileCopierBatchChunk extends FileCopierBatchStartChunk {
    protected static void runBatchCopy(final Activity activity,
                                     final java.util.List<MediaItem> items,
                                     final String srcFolderUri, final Creds srcCreds,
                                     final String destFolderUri, final boolean destIsSmb,
                                     final Creds destCreds, final String destTitle,
                                     final SmbClient smb, final CopyPolicy policy,
                                     final java.util.concurrent.atomic.AtomicBoolean cancelled,
                                     final CopySheet progress, final boolean isMove,
                                     final BatchListener listener) {
        TransferService.begin(activity.getApplicationContext());
        final java.util.List<Prepared> prepared = new java.util.ArrayList<>();
        long totalBytes = 0;
        for (MediaItem item : items) {
            Prepared p = new Prepared(item);
            if (!isInsideFolder(item, srcFolderUri)) {
                p.failure = "That file is not in this folder.";
                prepared.add(p);
                continue;
            }
            if (item.isDirectory) {
                if (FileCopier.isSelfCopyFolder(item, destFolderUri)) {
                    p.failure = "Cannot copy “" + item.name + "” into itself.";
                    prepared.add(p);
                    continue;
                }
                try {
                    if (item.isSmb) {
                        if (srcCreds == null) {
                            p.failure = "Sign-in rejected — NexPlayer could not copy this folder.";
                        } else {
                            p.tree = FolderTree.walkSmb(smb, item.uri, srcCreds.user, srcCreds.pass);
                        }
                    } else {
                        p.tree = FolderTree.walkLocal(new File(item.uri));
                    }
                    if (p.tree != null) {
                        p.size = FolderTree.totalBytes(p.tree);
                        totalBytes += p.size;
                    }
                } catch (Exception e) {
                    p.failure = classifyError(e, true);
                }
            } else {
                if (item.isSmb && srcCreds == null) {
                    p.failure = "Sign-in rejected — NexPlayer could not copy this file.";
                } else {
                    try {
                        if (item.isSmb) {
                            p.size = smb.openFile(item.uri, srcCreds.user, srcCreds.pass).length();
                        } else {
                            p.size = new File(item.uri).length();
                        }
                        totalBytes += p.size;
                    } catch (Exception e) {
                        p.failure = classifyError(e, true);
                    }
                }
            }
            prepared.add(p);
        }
        // Free space for the whole batch — refuse before a single
        // byte moves when it cannot fit. A failed check (some
        // servers do not report it) is skipped, never fatal.
        if (totalBytes > 0) {
            try {
                long free = -1;
                if (destIsSmb) {
                    SmbFile df = smb.openFile(ensureTrailingSlash(destFolderUri),
                            destCreds.user, destCreds.pass);
                    try { free = df.getDiskFreeSpace(); } catch (Exception ignored) {}
                } else {
                    free = new File(destFolderUri).getUsableSpace();
                }
                if (free >= 0 && free < totalBytes) {
                    String need = "Not enough space on the destination — these files need "
                            + MediaItem.formatSize(totalBytes) + ".";
                    for (Prepared p : prepared) {
                        if (p.failure == null) p.failure = need;
                    }
                }
            } catch (Exception ignored) { /* check skipped */ }
        }
        for (Prepared p : prepared) {
            if (p.failure != null) continue;
            if (p.item.isDirectory) {
                if (p.tree != null) for (FolderTree.Entry en : p.tree) if (!en.isDir) policy.filesTotal++;
            } else {
                policy.filesTotal++;
            }
        }
        final long fTotal = totalBytes;
        FileCopier.runOnUi(activity, new Runnable() {
            @Override public void run() {
                try { progress.setIndeterminate(fTotal <= 0); } catch (Exception ignored) {}
            }
        });
        int copiedItems = 0;
        final java.util.List<String> failures = new java.util.ArrayList<>();
        final java.util.List<String> skipped = new java.util.ArrayList<>();
        final java.util.List<DestinationMapping> destinations = new java.util.ArrayList<>();
        final long[] copiedBytes = new long[] { 0 };
        for (Prepared p : prepared) {
            if (FileCopier.isCancelled(cancelled)) break;
            if (p.failure != null) {
                failures.add(p.item.name + " — " + p.failure);
                continue;
            }
            if (p.item.isDirectory) {
                int r = copyFolderBatch(activity, p, srcCreds, destFolderUri, destIsSmb,
                        destCreds, smb, policy, cancelled, progress,
                        fTotal, copiedBytes, failures, skipped, destinations);
                if (r == BATCH_COPIED) copiedItems++;
            } else {
                java.util.List<String> created = new java.util.ArrayList<>();
                int r = copyFileBatch(activity, p.item, p.item.uri, srcCreds, destFolderUri,
                        destFolderUri, destIsSmb,
                        destCreds, smb, policy, cancelled, progress, fTotal, copiedBytes,
                        created, failures, skipped, destinations, p.size);
                if (r == FILE_OK) copiedItems++;
            }
        }
        final int fCopied = copiedItems;
        final boolean wasCancelled = FileCopier.isCancelled(cancelled);
        final java.util.List<String> srcUris = new java.util.ArrayList<>();
        for (MediaItem it : items) srcUris.add(it.uri);
        FileCopier.runOnUi(activity, new Runnable() {
            @Override public void run() {
                try { progress.dismiss(); } catch (Exception ignored) {}
                TransferService.end(activity.getApplicationContext());
                if (activity.isFinishing() || activity.isDestroyed()) {
                    // R10: the screen is gone but the transfer is
                    // not abandoned. A finished move still deletes
                    // its originals and migrates remembered state
                    // (application context, background thread) and
                    // posts a result notification; anything less
                    // keeps the originals and says so. No silent
                    // duplicates, no originals deleted blind.
                    if (isMove && !wasCancelled) {
                        FileCopier.finalizeMoveWithoutActivity(activity, items, srcCreds, smb,
                                fCopied, failures, skipped, destinations, destTitle);
                    } else {
                        TransferService.unregisterInFlight(srcUris);
                        if (isMove) {
                            TransferService.notifyResult(activity.getApplicationContext(),
                                    activity.getString(R.string.move_kept_title),
                                    activity.getString(R.string.copy_cancelled));
                        }
                    }
                    return;
                }
                // A move handed to the listener stays registered
                // until its delete + migration step finishes there;
                // every other outcome ends here.
                if (!isMove || wasCancelled) TransferService.unregisterInFlight(srcUris);
                if (wasCancelled) listener.onCancelled();
                else listener.onFinished(fCopied, failures, skipped, destinations);
            }
        });
    }

    /** v2.5-phone: copy ONE file inside a batch. Returns FILE_OK /
     *  FILE_SKIPPED / FILE_FAILED; the reason goes in failures (or
     *  the name in skipped) — the caller never has to guess. The
     *  shared CopyPolicy carries an "apply to all" answer across
     *  the whole batch. Progress is reported through the shared
     *  dialog (overall bytes). The created list gets the destination
     *  file when it lands (so a later cancel of the enclosing folder
     *  copy can remove it). A cancelled or failed copy never leaves
     *  a partial file behind. */
    protected static int copyFileBatch(final Activity activity, final MediaItem src,
                                     final String sourceKeyUri,
                                     final Creds srcCreds, final String destFolderUri,
                                     final String destKeyFolderUri,
                                     final boolean destIsSmb, final Creds destCreds,
                                     final SmbClient smb, final CopyPolicy policy,
                                     final java.util.concurrent.atomic.AtomicBoolean cancelled,
                                     final CopySheet progress, final long totalBytes,
                                     final long[] copiedBytes,
                                     final java.util.List<String> created,
                                     final java.util.List<String> failures,
                                     final java.util.List<String> skipped,
                                     final java.util.List<DestinationMapping> destinations,
                                     final long size) {
        // v3.4: top-level files arrive as a plain name, files inside a
        // copied folder as their rel path ("a/b.mkv") — every segment
        // must be a safe name (no "..", no separators).
        policy.filesDone++;
        String leaf = src.name.substring(src.name.lastIndexOf('/') + 1);
        FileCopier.setProgressMessage(activity, progress, activity.getString(R.string.copy_sheet_now, leaf,
                policy.filesDone, Math.max(policy.filesDone, policy.filesTotal)));
        if (!FolderTree.isSafeRel(src.name)) {
            failures.add(src.name + " — this name could write outside the destination folder, so it was not copied.");
            return FILE_FAILED;
        }
        String destFileUri = joinName(destFolderUri, src.name);
        // Same-file guard: copying a file onto itself must never
        // truncate it to zero bytes.
        if (sameFile(src, destFileUri)) {
            failures.add(src.name + " — source and destination are the same file.");
            return FILE_FAILED;
        }
        if (src.isSmb && srcCreds == null) {
            failures.add(src.name + " — sign-in rejected.");
            return FILE_FAILED;
        }
        if (destIsSmb && destCreds == null) {
            failures.add(src.name + " — sign-in rejected.");
            return FILE_FAILED;
        }
        // Conflict at the destination?
        boolean exists = false;
        try {
            if (destIsSmb) {
                exists = smb.openFile(destFileUri, destCreds.user, destCreds.pass).exists();
            } else {
                exists = new File(destFileUri).exists();
            }
        } catch (Exception e) {
            failures.add(src.name + " — " + classifyError(e, false));
            return FILE_FAILED;
        }
        String finalDestUri = destFileUri;
        String actualRel = src.name;
        if (exists) {
            int how = policy.fileConflict;
            String keepBoth = null;
            if (how == CopyPolicy.SKIP) {
                // "Apply to all + Skip" really applies: no re-ask.
                skipped.add(src.name);
                return FILE_SKIPPED;
            }
            if (how == CopyPolicy.ASK) {
                keepBoth = firstFreeName(activity, smb, destFolderUri, destIsSmb, destCreds, src.name);
                ConflictAnswer ans = FileCopier.askFileConflictBatch(activity, progress, leaf, destFolderUri,
                        keepBoth, Math.max(0, policy.filesTotal - policy.filesDone));
                if (ans.applyAll) {
                    policy.fileConflict = ans.choice == 0 ? CopyPolicy.OVERWRITE
                            : ans.choice == 1 ? CopyPolicy.KEEP_BOTH : CopyPolicy.SKIP;
                }
                if (ans.choice == 2) {
                    skipped.add(src.name);
                    return FILE_SKIPPED;
                }
                how = ans.choice == 0 ? CopyPolicy.OVERWRITE : CopyPolicy.KEEP_BOTH;
            }
            if (how == CopyPolicy.KEEP_BOTH) {
                if (keepBoth == null) {
                    keepBoth = firstFreeName(activity, smb, destFolderUri, destIsSmb, destCreds, src.name);
                }
                actualRel = keepBoth;
                finalDestUri = joinName(destFolderUri, keepBoth);
            }
            // OVERWRITE: finalDestUri stays the existing file, and
            // actualRel stays the asked-for name — which IS the
            // actual destination in that case.
        }
        // M4 last line of defence — SMB and local destinations
        // must resolve strictly inside the chosen folder, and a
        // local destination must not write through a symlink.
        if (!destContained(destFolderUri, finalDestUri)
                || (!destIsSmb && !localDestSymlinkSafe(destFolderUri, finalDestUri))) {
            failures.add(src.name + " — this name could write outside the destination folder, so it was not copied.");
            return FILE_FAILED;
        }
        // The destination file is busy while it is being written:
        // renaming/deleting the partial from another screen must
        // not corrupt the transfer or the move completion.
        String destKeyUri = FileOps.childRelUri(destKeyFolderUri, actualRel, destIsSmb, false);
        TransferService.registerInFlight(destKeyUri);
        String failure;
        try {
            failure = FileCopier.streamCopy(activity, src, srcCreds, finalDestUri, destIsSmb,
                    destCreds, smb, cancelled, progress, totalBytes, copiedBytes, size);
        } finally {
            TransferService.unregisterInFlight(destKeyUri);
        }
        if (FileCopier.isCancelled(cancelled)) {
            deletePartial(activity, smb, finalDestUri, destIsSmb, destCreds);
            return FILE_FAILED;
        }
        if (failure != null) {
            failures.add(src.name + " — " + failure);
            deletePartial(activity, smb, finalDestUri, destIsSmb, destCreds);
            return FILE_FAILED;
        }
        created.add(finalDestUri);
        // Report where it ACTUALLY landed, in key form — a move
        // migrates remembered state to this, not to destFileUri.
        destinations.add(new DestinationMapping(sourceKeyUri, destKeyUri, false, false));
        return FILE_OK;
    }

    /** v2.5-phone: copy ONE folder inside a batch. Returns
     *  BATCH_COPIED / BATCH_SKIPPED / BATCH_FAILED. The top-level
     *  conflict (a folder with the same name already at the
     *  destination) asks Merge / Keep both / Cancel; inside, files
     *  follow the shared CopyPolicy. Everything this folder creates
     *  is tracked, so a cancel removes the partial destination
     *  folder instead of leaving half a copy behind. A failure on
     *  one file inside is recorded and the rest still go. */
    protected static int copyFolderBatch(final Activity activity, final Prepared p,
                                       final Creds srcCreds, final String destFolderUri,
                                       final boolean destIsSmb, final Creds destCreds,
                                       final SmbClient smb, final CopyPolicy policy,
                                       final java.util.concurrent.atomic.AtomicBoolean cancelled,
                                       final CopySheet progress, final long totalBytes,
                                       final long[] copiedBytes,
                                       final java.util.List<String> failures,
                                       final java.util.List<String> skipped,
                                       final java.util.List<DestinationMapping> destinations) {
        MediaItem src = p.item;
        if (src.isSmb && srcCreds == null) {
            failures.add(src.name + " — sign-in rejected.");
            return BATCH_FAILED;
        }
        if (destIsSmb && destCreds == null) {
            failures.add(src.name + " — sign-in rejected.");
            return BATCH_FAILED;
        }
        if (!FolderTree.isSafeName(src.name)) {
            failures.add(src.name + " — this name could write outside the destination folder, so it was not copied.");
            return BATCH_FAILED;
        }
        String destTop = joinName(destFolderUri, src.name);
        if (!destContained(destFolderUri, destTop)
                || (!destIsSmb && !localDestSymlinkSafe(destFolderUri, destTop))) {
            failures.add(src.name + " — this name could write outside the destination folder, so it was not copied.");
            return BATCH_FAILED;
        }
        // Copying a folder onto itself (into its own parent, where it
        // already exists) is a self-copy — refuse it outright, before
        // the conflict dialog can offer to merge it into itself.
        if (FileCopier.sameFolder(src, destTop)) {
            failures.add(src.name + " — that folder is already here.");
            return BATCH_FAILED;
        }
        // Top-level conflict: a folder with this name is already there.
        boolean topExists = false;
        try {
            if (destIsSmb) {
                topExists = smb.openFile(destTop, destCreds.user, destCreds.pass).exists();
            } else {
                topExists = new File(destTop).exists();
            }
        } catch (Exception e) {
            failures.add(src.name + " — " + classifyError(e, false));
            return BATCH_FAILED;
        }
        String finalTop = destTop;
        String actualTopName = src.name;
        boolean merging = false;
        if (topExists) {
            String keepBoth = FileCopier.firstFreeFolderName(activity, smb, destFolderUri, destIsSmb,
                    destCreds, src.name);
            FolderAnswer ans = FileCopier.askFolderConflictBatch(activity, progress, src.name,
                    destIsSmb ? SmbClient.stripCredentials(destFolderUri) : destFolderUri,
                    keepBoth);
            if (ans == FolderAnswer.CANCEL) {
                skipped.add(src.name);
                return BATCH_SKIPPED;
            }
            if (ans == FolderAnswer.KEEP_BOTH) {
                actualTopName = keepBoth;
                finalTop = joinName(destFolderUri, keepBoth);
            } else merging = true;
        }
        // Actual destinations inside this folder, collected locally
        // and only reported when the whole folder copied — a failed
        // or cancelled folder must not migrate any keys.
        final java.util.List<DestinationMapping> folderDestinations = new java.util.ArrayList<>();
        String destKeyTop = FileOps.childUri(destFolderUri, actualTopName, destIsSmb, true);
        // Everything this folder creates — removed on cancel.
        final java.util.List<String> created = new java.util.ArrayList<>();
        if (!merging) {
            try {
                if (destIsSmb) smb.openFile(finalTop, destCreds.user, destCreds.pass).mkdir();
                else new File(finalTop).mkdir();
                created.add(finalTop);
            } catch (Exception e) {
                failures.add(src.name + " — " + classifyError(e, false));
                return BATCH_FAILED;
            }
        }
        int failedFiles = 0;
        for (FolderTree.Entry en : p.tree) {
            if (FileCopier.isCancelled(cancelled)) break;
            // v3.4: a name from the server that is not a safe path
            // segment (or sits under one) is never written anywhere.
            if (en.unsafeName || !FolderTree.isSafeRel(en.rel)) {
                if (!en.isDir) {
                    failures.add(en.rel + " — this name could write outside the destination folder, so it was not copied.");
                    failedFiles++;
                }
                continue;
            }
            if (en.isDir) {
                // Create the subfolder (a merge may already have it).
                String destDir = joinName(finalTop, en.rel);
                if (!destContained(finalTop, destDir)
                        || (!destIsSmb && !localDestSymlinkSafe(finalTop, destDir))) {
                    failures.add(en.rel + " — this name could write outside the destination folder, so it was not copied.");
                    failedFiles++;
                    continue;
                }
                try {
                    boolean exists;
                    if (destIsSmb) {
                        exists = smb.openFile(destDir, destCreds.user, destCreds.pass).exists();
                    } else {
                        exists = new File(destDir).exists();
                    }
                    if (!exists) {
                        if (destIsSmb) smb.openFile(destDir, destCreds.user, destCreds.pass).mkdir();
                        else new File(destDir).mkdir();
                        created.add(destDir);
                    }
                } catch (Exception e) {
                    failures.add(en.rel + " — " + classifyError(e, false));
                    failedFiles++;
                }
                continue;
            }
            // A file inside the folder: its name is the rel path
            // ("a/b.mkv"), so it is joined onto the TOP folder —
            // conflicts show the rel path, which is what the user
            // recognises. v3.4 fix: before, it was joined onto
            // top/a, giving top/a/a/b.mkv, so every file inside a
            // subfolder of a copied folder failed.
            String entryDestFolder = finalTop;
            MediaItem entryItem = new MediaItem(en.rel, en.uri, false, src.isSmb, en.size);
            // Source key in listing form (built from the folder's
            // listed URI + encoded rel), not the walk's raw URI.
            String sourceKey = FileOps.childRelUri(src.uri, en.rel, src.isSmb, false);
            int r = copyFileBatch(activity, entryItem, sourceKey, srcCreds, entryDestFolder,
                    destKeyTop, destIsSmb,
                    destCreds, smb, policy, cancelled, progress, totalBytes, copiedBytes,
                    created, failures, skipped, folderDestinations, en.size);
            if (r == FILE_FAILED) failedFiles++;
            // FILE_SKIPPED (a conflict answered Cancel) is not a
            // failure — it is already in the skipped list.
        }
        if (FileCopier.isCancelled(cancelled)) {
            // Remove the partial destination folder (everything this
            // folder created) — never leave half a copy behind.
            FileCopier.deleteCreated(activity, smb, created, destIsSmb, destCreds);
            return BATCH_FAILED;
        }
        if (failedFiles > 0) return BATCH_FAILED;
        destinations.add(new DestinationMapping(src.uri, destKeyTop, true, merging));
        destinations.addAll(folderDestinations);
        return BATCH_COPIED;
    }

    /** v2.5-phone: the stream copy itself (batch path). Copies src
     *  to destFileUri, updating the shared progress dialog (overall
     *  bytes) and stopping early when cancelled. Returns null on
     *  success, the real reason on failure. Never shows UI itself. */
}
