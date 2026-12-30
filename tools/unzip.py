import os
import stat
import sys
import zipfile

# Only called on the verified NDK and Ninja archives. Preserve Unix symlinks.
with zipfile.ZipFile(sys.argv[1]) as z:
    for item in z.infolist():
        mode = item.external_attr >> 16
        if stat.S_ISLNK(mode):
            os.makedirs(os.path.dirname(item.filename), exist_ok=True)
            if not os.path.islink(item.filename):
                os.symlink(z.read(item), item.filename)
        else:
            path = z.extract(item)
            if mode & 0o111:
                os.chmod(path, 0o755)
