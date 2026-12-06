package neel.nex.player;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

/** Open a network stream URL (http/https/rtsp/…) in the player. */
public class StreamsActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_streams);
        findViewById(R.id.btnPlayStream).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String url = ((EditText) findViewById(R.id.etStreamUrl)).getText().toString().trim();
                if (url.isEmpty()) {
                    Toast.makeText(StreamsActivity.this, "Enter a stream URL", Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent i = new Intent(StreamsActivity.this, PlayerActivity.class);
                i.putExtra(PlayerActivity.EXTRA_URI, url);
                i.putExtra(PlayerActivity.EXTRA_TITLE, url);
                startActivity(i);
            }
        });
    }
}
