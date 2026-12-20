// SPDX-License-Identifier: GPL-3.0-or-later
package main

import "testing"

// Slim keeps the essential and Android-backed daemons, drops the rest (SpringBoard
// included), and clears AppExtensions; the normal prune leaves SpringBoard in place.
func TestSlimPruneKeepsAndroidBackedOnly(t *testing.T) {
	job := func(label string) map[string]any {
		return map[string]any{"Label": label, "Program": "/usr/libexec/" + label}
	}
	doc := map[string]any{
		"LaunchDaemons": map[string]any{
			"/a": job("com.apple.backboardd"),
			"/b": job("com.apple.locationd"),
			"/c": job("com.apple.mediaserverd"),
			"/d": job("com.apple.SpringBoard"),
			"/e": job("com.apple.telephonyutilities.telephonyutilities"),
			"/f": job("com.apple.weatherd"),
		},
		"AppExtensions": map[string]any{"/w": job("com.apple.weather.widget")},
	}
	pruneLaunchdDocWith(doc, false, true, true)
	jobs := doc["LaunchDaemons"].(map[string]any)
	for _, keep := range []string{"/a", "/b", "/c"} {
		if _, ok := jobs[keep]; !ok {
			t.Fatalf("slim dropped %s", keep)
		}
	}
	for _, drop := range []string{"/d", "/e", "/f"} {
		if _, ok := jobs[drop]; ok {
			t.Fatalf("slim kept %s", drop)
		}
	}
	if got := len(doc["AppExtensions"].(map[string]any)); got != 0 {
		t.Fatalf("slim kept %d AppExtensions", got)
	}

	normal := map[string]any{
		"LaunchDaemons": map[string]any{"/d": job("com.apple.SpringBoard")},
	}
	pruneLaunchdDocWith(normal, false, true, false)
	if _, ok := normal["LaunchDaemons"].(map[string]any)["/d"]; !ok {
		t.Fatal("normal prune dropped SpringBoard")
	}
	if got := launchdPruneStampMode(t.TempDir(), true); got[len(got)-6:] != "slim\n" {
		t.Fatalf("slim stamp = %q", got)
	}
}
