package com.zmn.pinbot;

import android.content.Intent;
import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;

public class MainActivity extends AppCompatActivity {

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        MaterialButton btnCalc = findViewById(R.id.buttonCalculator);
        MaterialButton btnBot  = findViewById(R.id.buttonBot);

        btnCalc.setOnClickListener(v ->
                startActivity(new Intent(this, CalculatorActivity.class)));

        btnBot.setOnClickListener(v -> {
            // пока ничего: можно показать Toast
            // Toast.makeText(this,"Скоро!",Toast.LENGTH_SHORT).show();
        });
    }
}
