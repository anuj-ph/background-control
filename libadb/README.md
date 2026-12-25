# libadb-android 3.1.1

From [MuntashirAkon/libadb-android](https://github.com/MuntashirAkon/libadb-android) at `5c2acd4`, used under [Apache-2.0](LICENSE.txt).

One change, in `AdbConnection.open` and `AdbStream.isOpened`: opening a stream could wait forever when the reply came back quickly.
