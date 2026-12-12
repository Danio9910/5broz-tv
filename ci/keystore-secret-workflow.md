# Pending CI change (needs GitHub "workflows" permission to land)

The Muse GitHub integration cannot push `.github/workflows/*` (403), so this
snippet is ready to paste into `.github/workflows/build-apk.yml` right before
the "Build release APK" step. Until it lands, CI keeps using the committed
fallback keystore and the appversion SHA-256 is published manually.

```yaml
      - name: Prepare signing key
        env:
          KEYSTORE_BASE64: ${{ secrets.KEYSTORE_BASE64 }}
        run: |
          if [ -n "$KEYSTORE_BASE64" ]; then
            echo "$KEYSTORE_BASE64" | base64 -d > "$RUNNER_TEMP/5broz.jks"
            echo "KEYSTORE_PATH=$RUNNER_TEMP/5broz.jks" >> "$GITHUB_ENV"
            echo "Signing key: from secret"
          else
            echo "Signing key: committed fallback (add KEYSTORE_BASE64 secret, see SECURITY.md)"
          fi
```

And in the "Rename APK" step, after copying `5broz.apk`, add
`sha256sum 5broz.apk | tee 5broz.apk.sha256`, and publish both files in the
"Publish to Release" step (`files:` list with `5broz.apk` and
`5broz.apk.sha256`). The Gradle side already honours `KEYSTORE_PATH`.
