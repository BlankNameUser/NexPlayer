package neel.nex.player;

import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * SMB User Mode setup: auto-scan the network for SMB servers, tap a server
 * to see its shares, tap a share to open it.
 * Manual entry is always available (prefilled with the author's router the router's address).
 * Saved servers are remembered in Prefs.
 *
 * v4 credential fix (root cause of the v3 "Access denied" with no prompt):
 *  savedCreds() used to return ["",""] when a saved entry had an empty
 *  username — e.g. an entry saved by a Guest tap or a manual CONNECT with
 *  blank fields. onRowClick treated that non-null result as "we have
 *  credentials" and listed shares as guest, the router rejected it, and
 *  showShares() only wrote "Access denied" into the status line with no
 *  way to retry. Now: an empty username is NOT a saved credential (see
 *  Prefs.credsFor), tapping a server with no real saved login ALWAYS
 *  shows the username/password dialog FIRST, a failed listing offers
 *  the dialog again with Cancel, and saved entries are deduped by host
 *  (Prefs.saveServer) so a stale empty entry can never shadow real creds.
 */
/** Chunk of SmbSetupActivity — split for size only; behavior identical to the
 *  original single file. See SmbSetupActivity for the assembled class. */
abstract class SmbSetupStateChunk extends ThemedActivity {
    protected abstract SmbSetupActivity selfSmbSetupActivity();
    protected static final int LEVEL_SERVERS = 0;
    protected static final int LEVEL_SHARES = 1;

    protected TextView status;
    protected RecyclerView list;
    protected ServerListAdapter adapter;
    protected Button btnScan;
    protected ImageView scanSpinner;
    protected final List<SmbClient.SmbServer> foundServers = new ArrayList<>();
    protected final List<String> shareRows = new ArrayList<>();
    protected ShareListAdapter shareAdapter;
    protected boolean showingShares = false;
    protected int level = LEVEL_SERVERS;
    protected String currentHost;
    protected String pendingUser = "";
    protected String pendingPass = "";
    /** True while the current share listing is a guest-first attempt —
     *  an auth failure on it means "ask for credentials", not "give up". */
    protected boolean guestFirstAttempt = false;
    /** v11: auto-show the sign-in dialog at most once per listing, so a
     *  wrong password cannot loop dialogs; the explicit "Sign in"
     *  button always works regardless of this flag. */
    protected boolean credPromptShown = false;
    /** v2.5.6: true once the share-name dialog has been offered for
     *  the current listing attempt — same one-shot guard as
     *  credPromptShown, so a failed listing never loops dialogs. */
    protected boolean sharePromptShown = false;
    protected android.widget.Button btnSignIn;
    /** v13: "Details" button — full diagnostics in a dialog (with
     *  Copy) instead of a wall of text in the status line. */
    protected android.widget.Button btnDetails;
    /** v13: full diagnostics text for the last failed listing, shown
     *  only behind the Details button. */
    protected String lastErrorDetails;
    /** 4.5.0: scan/share-listing generation — forgetting a server
     *  bumps it, so a scan or listing still in flight can neither
     *  re-cache the forgotten host nor show its old shares. */
    protected int listingGen = 0;
    /** 4.5.0: DataWipe generation when the pending login was
     *  obtained (see BrowserActivity.credGen). */
    protected long credGen = DataWipe.generation();
    protected SmbClient smb; // H1: built in onCreate with Context
}
