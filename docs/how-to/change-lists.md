# How to add and remove list elements

Use this to change some elements of a list property without a write of the whole list.

1. Encode the elements with the datatype of the property.
2. Call `addListElement` or `removeListElement`.

```java
PropertyReference list = PropertyReference.of(PropertyIdentifier.RECIPIENT_LIST);
ObjectIdentifier notificationClass = ObjectIdentifier.of(ObjectType.NOTIFICATION_CLASS, 1);
client.addListElement(device, notificationClass, list,
        Datatypes.listOf(Destination.TYPE).encode(List.of(destination)));
```

The device changes all the elements or none. A refusal ends the stage with a `BACnetErrorException`. Its
`firstFailedElement` gives the position of the element at fault, from 1.
