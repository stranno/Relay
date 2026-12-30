package relay.app;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import java.util.ArrayList;
import java.util.List;
import relay.remote.PlaybackWire;
import relay.remote.TrackWire;
import relay.remote.TrackWire.Kind;

/** One menu per playback session, used exclusively on the player thread. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class WatchTracks {
    private record Choice(TrackGroup group, int index, TrackWire.Row row) {}
    private String revision;
    private Kind menu;
    private List<Choice> choices;

    // Null means the selection was accepted. RelayPlayback then sends a normal snapshot.
    String handle(Player player, String[] request) {
        if (request.length != 7) return PlaybackWire.error("TRACK");
        boolean select = request[1].equals("SELECT");
        Kind kind;
        int index;
        try {
            kind = Kind.valueOf(request[4]);
            index = Integer.parseInt(request[6]);
        } catch (IllegalArgumentException ex) { return PlaybackWire.error("TRACK"); }
        if (!TrackWire.valid(kind, request[5], index, select)) return PlaybackWire.error("TRACK");
        if (!player.isCommandAvailable(Player.COMMAND_GET_TRACKS)
                || !player.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS))
            return PlaybackWire.error("UNSUPPORTED");

        int type = kind == Kind.AUDIO ? C.TRACK_TYPE_AUDIO : C.TRACK_TYPE_TEXT;
        List<Choice> current = new ArrayList<>();
        for (Tracks.Group group : player.getCurrentTracks().getGroups()) {
            if (group.getType() != type) continue;
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i)) continue;
                if (current.size() == TrackWire.LIMIT) return PlaybackWire.error("LIMIT");
                current.add(new Choice(group.getMediaTrackGroup(), i,
                        describe(group.getTrackFormat(i), group.isTrackSelected(i))));
            }
        }
        if (!select && index == 0) {
            revision = PlaybackWire.randomHex(8);
            choices = current;
            menu = kind;
        } else if (menu != kind || !request[5].equals(revision) || !current.equals(choices)) {
            return PlaybackWire.error("STALE");
        }
        if (!select) {
            if (index != 0 && index >= current.size()) return PlaybackWire.error("TRACK");
            List<TrackWire.Row> rows = new ArrayList<>();
            for (Choice choice : current) rows.add(choice.row());
            return TrackWire.encode(request[3], kind, revision, index, rows);
        }
        if (index > current.size()) return PlaybackWire.error("TRACK");
        revision = null; // consume the menu even when the new selection is asynchronous
        var builder = player.getTrackSelectionParameters().buildUpon()
                .clearOverridesOfType(type).setTrackTypeDisabled(type, index == 0);
        if (index > 0) {
            Choice choice = current.get(index - 1);
            builder.setOverrideForType(new TrackSelectionOverride(choice.group(), choice.index()));
        }
        player.setTrackSelectionParameters(builder.build());
        return null;
    }

    private static TrackWire.Row describe(Format format, boolean selected) {
        String language = relay.core.TrackPolicy.language(format.language, format.label);
        if (language == null || language.length() > 20 || !language.matches("[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,8}){0,2}"))
            language = "und";
        String codec = switch (String.valueOf(format.sampleMimeType)) {
            case "audio/mp4a-latm" -> "AAC";
            case "audio/mpeg" -> "MP3";
            case "audio/ac3" -> "AC3";
            case "audio/eac3" -> "EAC3";
            case "audio/eac3-joc" -> "EAC3-JOC";
            case "audio/true-hd" -> "TrueHD";
            case "audio/vnd.dts" -> "DTS";
            case "audio/vnd.dts.hd" -> "DTS-HD";
            case "audio/flac" -> "FLAC";
            case "audio/opus" -> "Opus";
            case "audio/vorbis" -> "Vorbis";
            case "application/x-subrip" -> "SRT";
            case "text/x-ssa" -> "ASS";
            case "text/vtt", "application/x-mp4-vtt" -> "VTT";
            case "application/pgs" -> "PGS";
            case "application/ttml+xml" -> "TTML";
            default -> "-";
        };
        int flags = 0;
        if ((format.selectionFlags & C.SELECTION_FLAG_FORCED) != 0) flags |= TrackWire.FORCED;
        if ((format.roleFlags & C.ROLE_FLAG_COMMENTARY) != 0) flags |= TrackWire.COMMENTARY;
        if ((format.roleFlags & C.ROLE_FLAG_DESCRIBES_VIDEO) != 0) flags |= TrackWire.DESCRIPTION;
        if ((format.roleFlags & C.ROLE_FLAG_CAPTION) != 0) flags |= TrackWire.CAPTIONS;
        int channels = format.channelCount;
        return new TrackWire.Row(language, codec, channels > 0 && channels <= 99 ? channels : 0, flags, selected);
    }
}
