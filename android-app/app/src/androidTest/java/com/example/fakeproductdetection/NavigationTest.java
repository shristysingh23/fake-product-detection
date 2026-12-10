package com.example.fakeproductdetection;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

@RunWith(AndroidJUnit4.class)
public class NavigationTest {

    @Test
    public void bottomNavigationOpensEveryPrimaryDestination() {
        ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class);
        try {
            onView(withText("Your everyday product check")).check(matches(isDisplayed()));

            onView(withId(R.id.navigation_scan)).perform(click());
            onView(withText("Scan a product")).check(matches(isDisplayed()));

            onView(withId(R.id.navigation_history)).perform(click());
            onView(withText("Scan history")).check(matches(isDisplayed()));

            onView(withId(R.id.navigation_products)).perform(click());
            onView(withText("Product database")).check(matches(isDisplayed()));

            onView(withId(R.id.navigation_profile)).perform(click());
            onView(withText("Profile & settings")).check(matches(isDisplayed()));

            onView(withId(R.id.navigation_home)).perform(click());
            onView(withText("Your everyday product check")).check(matches(isDisplayed()));
        } finally {
            scenario.close();
        }
    }
}
