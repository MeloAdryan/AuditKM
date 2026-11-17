from rest_framework import filters, mixins, viewsets

from accounts.models import User
from .models import Place
from .permissions import PlacePermission
from .serializers import PlaceSerializer


class PlaceViewSet(
    mixins.ListModelMixin,
    mixins.RetrieveModelMixin,
    mixins.CreateModelMixin,
    mixins.UpdateModelMixin,
    viewsets.GenericViewSet,
):
    serializer_class = PlaceSerializer
    permission_classes = [PlacePermission]
    filter_backends = [filters.SearchFilter]
    search_fields = ["name", "address"]

    def get_queryset(self):
        user = self.request.user

        queryset = Place.objects.order_by("name", "id")

        if not user.is_authenticated:
            return queryset.none()

        if user.is_superuser or user.role in {
            User.Role.ADMIN,
            User.Role.MANAGER,
        }:
            return queryset

        if user.role == User.Role.DRIVER:
            return queryset.filter(is_active=True)

        return queryset.none()