import com.android.aapt.Resources.XmlNode;
import java.util.HashMap;
import java.util.zip.ZipFile;

/** Read the actual base module manifest using AGP's own protobuf bindings. */
class VerifyBundle {
    public static void main(String[] args) throws Exception {
        try (var bundle = new ZipFile(args[0])) {
            var entry = bundle.getEntry("base/manifest/AndroidManifest.xml");
            var manifest = XmlNode.parseFrom(bundle.getInputStream(entry)).getElement();
            var fields = new HashMap<String, String>();
            for (var attr : manifest.getAttributeList()) {
                if (!attr.getNamespaceUri().isEmpty() &&
                    !"http://schemas.android.com/apk/res/android".equals(attr.getNamespaceUri())) continue;
                var item = attr.getCompiledItem();
                String value = attr.getValue();
                if (item.hasPrim()) value = Integer.toString(item.getPrim().getIntDecimalValue());
                if (item.hasStr()) value = item.getStr().getValue();
                fields.put(attr.getName(), value);
            }
            if (!"manifest".equals(manifest.getName()) || !args[1].equals(fields.get("package")) ||
                !args[2].equals(fields.get("versionCode")) || !args[3].equals(fields.get("versionName"))) {
                throw new IllegalStateException("AAB package or version mismatch");
            }
            System.out.printf("Verified AAB package=%s versionCode=%s versionName=%s%n", args[1], args[2], args[3]);
        }
    }
}
