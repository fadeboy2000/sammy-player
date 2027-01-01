"""Makes the tagged files used by DataTest. Needs ffmpeg, mutagen and pillow."""
import base64, io, os, subprocess
from PIL import Image
from mutagen.flac import FLAC, Picture
from mutagen.id3 import APIC, ID3, TALB, TCON, TDRC, TIT2, TPE1, TRCK, USLT
from mutagen.mp4 import MP4, MP4Cover
from mutagen.oggopus import OggOpus
from mutagen.oggvorbis import OggVorbis
d = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../app/src/test/resources")
p = lambda n: os.path.join(d, n)
ff = lambda out, *a: subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-f", "lavfi", "-i", "sine=440:duration=3", *a, p(out)], check=True)
b = io.BytesIO(); Image.effect_noise((300, 300), 90).convert("RGB").save(b, "JPEG", quality=95); jpg = b.getvalue()
T, A, L, G, Y, N, W = "晴天測試", "示範歌手", "示範專輯", "Jazz", "2019", "7", "[00:01.00]第一句"
ff("a.mp3", "-b:a", "64k"); ff("a.flac"); ff("a.m4a"); ff("a.ogg", "-c:a", "libvorbis"); ff("a.opus", "-c:a", "libopus")
ff("a.wav", "-ar", "8000", *sum((["-metadata", f"{k}={v}"] for k, v in dict(title=T, artist=A, album=L, genre=G, date=Y, track=N).items()), []))
i = ID3()
for f in (TIT2(3, T), TPE1(1, A), TALB(3, L), TCON(0, "(8)"), TDRC(3, Y), TRCK(0, N + "/12"), USLT(1, "chi", "", W), APIC(1, "image/jpeg", 3, "封面", jpg)): i.add(f)
i.save(p("a.mp3"), v1=0)
pic = Picture(); pic.type = 3; pic.mime = "image/jpeg"; pic.data = jpg
for cls, n in ((FLAC, "a.flac"), (OggVorbis, "a.ogg"), (OggOpus, "a.opus")):
    f = cls(p(n)); f.update({"title": T, "artist": A, "album": L, "genre": G, "date": Y, "tracknumber": N, "lyrics": W})
    if cls is FLAC: f.add_picture(pic)
    else: f["metadata_block_picture"] = base64.b64encode(pic.write()).decode()
    f.save()
m = MP4(p("a.m4a")); m.update({"\xa9nam": T, "\xa9ART": A, "\xa9alb": L, "\xa9gen": G, "\xa9day": Y, "trkn": [(7, 12)], "\xa9lyr": W, "covr": [MP4Cover(jpg)]}); m.save()
