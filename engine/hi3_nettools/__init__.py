"""Hi3-Nettools — host-based network discovery and penetration toolkit.

The engine orchestrates proven network tools behind a uniform async interface:
every capability is a :class:`~hi3_nettools.base.NetTool` that yields a stream of
:class:`~hi3_nettools.models.Event` objects. The CLI and the web dashboard are
both built from the same :mod:`~hi3_nettools.registry`.
"""

__version__ = "0.25.0"
