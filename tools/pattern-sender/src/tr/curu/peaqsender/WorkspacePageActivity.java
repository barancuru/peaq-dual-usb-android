package tr.curu.peaqsender;
import android.app.Activity;
import android.os.Bundle;
import android.widget.*;
public final class WorkspacePageActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);String label=getIntent().getStringExtra("label");
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);layout.setPadding(50,60,50,40);
        layout.setBackgroundColor("A".equals(label)?0xff004d40:0xff123c76);
        TextView title=new TextView(this);title.setText("Bağımsız çalışma alanı "+label+"\nAndroid ekranı: "+getDisplay().getDisplayId());
        title.setTextColor(0xffffffff);title.setTextSize(36);layout.addView(title);
        EditText input=new EditText(this);input.setText("Bu pencerenin kendi metin alanı var: "+label);input.setTextColor(0xffffffff);layout.addView(input);
        final int[] count={0};Button button=new Button(this);button.setText("Sayaç: 0");button.setOnClickListener(v->{button.setText("Sayaç: "+(++count[0]));WorkspaceControlActivity.log(label+" sayacı: "+count[0]+"\n");});layout.addView(button);
        setContentView(layout);
    }
}
