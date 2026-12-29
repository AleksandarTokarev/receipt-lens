package local.receiptlens;

import android.util.Base64;
import org.json.JSONException;
import org.json.JSONObject;

/** One in-memory report. A confirmation always refers to the exact draft reviewed. */
final class Irregularity {
    static final int LIMIT = 300;
    static final Irregularity EMPTY = new Irregularity("", "", "", null);
    final String subject, location, description;
    final byte[] photo;

    Irregularity(String subject, String location, String description, byte[] photo) {
        this.subject = subject;
        this.location = location;
        this.description = description;
        this.photo = photo;
    }

    Irregularity withPhoto(byte[] jpeg) {
        return new Irregularity(subject, location, description, jpeg);
    }

    boolean empty() {
        return subject.trim().isEmpty() && location.trim().isEmpty()
                && description.trim().isEmpty() && photo == null;
    }

    int invalidField() {
        if (subject.trim().isEmpty()) return R.string.incident_subject;
        if (location.trim().isEmpty()) return R.string.incident_location;
        if (description.trim().isEmpty() || description.length() > LIMIT) return R.string.incident_description;
        return 0;
    }

    JSONObject payload(String email) throws JSONException {
        JSONObject body = new JSONObject().put("subject", subject.trim())
                .put("location", location.trim()).put("description", description.trim())
                .put("username", email);
        if (photo != null) body.put("image", "data:image/jpeg;base64,"
                + Base64.encodeToString(photo, Base64.NO_WRAP));
        return body;
    }
}
